package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionPlan;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticClassifier;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.function.Function;
import java.util.function.UnaryOperator;

public final class PagedAcousticTopologyCompiler {
    public record Output(Path staging, Path scratch, long revision, boolean requiresNavigation, boolean requiresMatchTemplate) {}

    @FunctionalInterface
    public interface Sections {
        AcousticSectionSnapshot section(AcousticPageKey key);
    }

    private record Totals(long sections, long cells) {}

    private record Scratch(Path directory) implements Closeable {
        @Override
        public void close() throws IOException { FileTreeOps.deleteTree(directory); }
    }

    private PagedAcousticTopologyCompiler() {}

    public static PagedAcousticFile.Descriptor compile(MapDefinition map, AcousticBounds bounds, Sections sections,
            Output output, Runnable checkpoint) throws IOException {
        checkpoint.run();
        boolean staged = false;
        try (var scratch = new Scratch(Files.createTempDirectory(output.scratch(), "acoustic-compile-"))) {
            var directory = scratch.directory();
            Function<BlockPos, BlockState> stateAt = pos -> detachedState(bounds, sections, pos);
            Path spool = directory.resolve("capture.pages");
            var totals = classify(map, bounds, sections, stateAt, spool, checkpoint);
            var descriptor = new PagedAcousticFile.Descriptor(map.worldTemplateId(), output.revision(), bounds,
                totals.sections(), totals.cells(), output.requiresNavigation(), output.requiresMatchTemplate());

            Path raw = directory.resolve("classified.bin");
            try (var pages = new SpoolReader(spool)) {
                PagedAcousticFile.writePages(raw, descriptor, pages, checkpoint);
            }
            Files.delete(spool);

            Path current = directory.resolve("resolved.bin");
            try (var source = open(raw, descriptor, checkpoint)) {
                AcousticPageValidation.withComponents(source, directory, checkpoint, false, rooms -> {
                    var houses = PortalBoundaryCompiler.houseOwners(map, rooms::roomAt);
                    var rewrite = new Rewrite(source, portal ->
                        PortalBoundaryCompiler.resolvePortal(map, portal, rooms::roomAt, houses, stateAt), null);
                    PagedAcousticFile.writePages(current, descriptor, rewrite, checkpoint);
                    return null;
                });
            }
            Files.delete(raw);

            Path alternate = directory.resolve("resolved-next.bin");
            while (rebuildRooms(map, current, alternate, directory, descriptor, stateAt, checkpoint)) {
                Files.delete(current);
                Files.move(alternate, current);
            }

            try (var source = open(alternate, descriptor, checkpoint)) {
                source.validateTopology(directory, checkpoint);
            }
            checkpoint.run();
            Files.move(alternate, output.staging());
            staged = true;
            return descriptor;
        } catch (IOException | RuntimeException failure) {
            if (staged) ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(output.staging()), failure);
            if (failure instanceof UncheckedIOException io) throw io.getCause();
            throw failure;
        }
    }

    private static boolean rebuildRooms(MapDefinition map, Path current, Path next, Path directory,
            PagedAcousticFile.Descriptor descriptor, Function<BlockPos, BlockState> stateAt, Runnable checkpoint) throws IOException {
        try (var source = open(current, descriptor, checkpoint)) {
            return AcousticPageValidation.withComponents(source, directory, checkpoint, true, rooms -> {
                var rewrite = new Rewrite(source, portal -> PortalBoundaryCompiler.removeIfRedundant(portal, rooms::roomAt), rooms);
                PagedAcousticFile.writePages(next, descriptor, rewrite, checkpoint);
                if (!rewrite.changed) validatePhysicalDoors(map, source, rooms, stateAt, checkpoint);
                return rewrite.changed;
            });
        }
    }

    private static void validatePhysicalDoors(MapDefinition map, PagedAcousticFile source, AcousticPageValidation rooms,
            Function<BlockPos, BlockState> stateAt, Runnable checkpoint) throws IOException {
        var houses = DoorBoundaryValidator.houseRooms(map, rooms::roomAt);
        for (long ordinal = 0; ordinal < source.descriptor().pageCount(); ordinal++) {
            checkpoint.run();
            var page = source.readPage(ordinal);
            for (int cell = 0; cell < AcousticPageKey.CELL_COUNT; cell++) {
                var portal = page.portalAt(cell);
                if (portal == null || portal.doorHalf() != DoubleBlockHalf.LOWER || portal.decorative()) continue;
                if (map.kind() == MapKind.MATCH) {
                    var upperPos = portal.position().above();
                    var upperKey = AcousticPageKey.containing(upperPos);
                    var upperPage = page.key().equals(upperKey) ? page : source.readPage(upperKey).orElseThrow();
                    var upper = upperPage.portalAt(AcousticPageKey.localCell(upperPos));
                    if (!DoorBoundaryValidator.protectsHouse(portal, upper, rooms::roomAt, houses)) continue;
                }
                DoorBoundaryValidator.validateCollision(portal, stateAt);
            }
        }
    }

    private static PagedAcousticFile open(Path path, PagedAcousticFile.Descriptor descriptor, Runnable checkpoint) throws IOException {
        return PagedAcousticFile.open(path, descriptor.templateId(), descriptor.revision(), checkpoint);
    }

    private static Totals classify(MapDefinition map, AcousticBounds bounds, Sections sections,
            Function<BlockPos, BlockState> stateAt, Path spool, Runnable checkpoint) throws IOException {
        var cursor = new AcousticSectionPlan.Cursor(bounds, map.playArea());
        var classifier = new AcousticClassifier();
        long pageCount = 0;
        long cells = 0;
        try (var output = new DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(spool)))) {
            while (!cursor.complete()) {
                checkpoint.run();
                var position = cursor.advance();
                if (position == null) continue;
                var key = new AcousticPageKey(position.x(), position.y(), position.z());
                var page = classifyPage(map, bounds, key, requireSection(sections, key), classifier, stateAt);
                if (page == null) continue;

                var bytes = AcousticPageCodec.encode(page);
                output.writeInt(key.x());
                output.writeInt(key.y());
                output.writeInt(key.z());
                output.writeInt(bytes.remaining());
                output.write(bytes.array(), bytes.position(), bytes.remaining());
                pageCount++;
                cells = Math.addExact(cells, page.nonSolidCount());
            }
        }
        return new Totals(pageCount, cells);
    }

    private static AcousticTopologyPage classifyPage(MapDefinition map, AcousticBounds bounds, AcousticPageKey key,
            AcousticSectionSnapshot section, AcousticClassifier classifier, Function<BlockPos, BlockState> stateAt) {
        var cells = new AcousticCellType[AcousticPageKey.CELL_COUNT];
        var portals = new ArrayList<PortalDescriptor>();
        boolean present = false;
        for (int index = 0; index < cells.length; index++) {
            var position = key.position(index);
            int x = position.getX(), y = position.getY(), z = position.getZ();
            if (!bounds.contains(x, y, z) || !map.playArea().contains(x, z)) {
                cells[index] = AcousticCellType.SOLID;
                continue;
            }
            var state = section.stateAt(x, y, z);
            var type = classifier.classify(state);
            cells[index] = type;
            if (type != AcousticCellType.SOLID) present = true;
            if (type == AcousticCellType.PORTAL) {
                var portal = PortalDescriptor.capture(position, state);
                if (portal.kind() == PortalKind.DOOR)
                    PortalBoundaryCompiler.validateDoor(portal.doorHalf() == DoubleBlockHalf.UPPER ? position.below() : position, stateAt);
                portals.add(portal);
            }
        }
        return present ? AcousticTopologyPage.classified(key, cells, portals) : null;
    }

    private static BlockState detachedState(AcousticBounds bounds, Sections sections, BlockPos position) {
        int x = position.getX(), y = position.getY(), z = position.getZ();
        if (!bounds.contains(x, y, z)) throw PortalBoundaryCompiler.failure("door_outside_bounds", position);
        var key = AcousticPageKey.containing(position);
        return requireSection(sections, key).stateAt(x, y, z);
    }

    private static AcousticSectionSnapshot requireSection(Sections sections, AcousticPageKey key) {
        var section = sections.section(key);
        if (section == null) throw new IllegalArgumentException("Missing captured acoustic section " + key);
        return section;
    }

    private static final class SpoolReader implements PagedAcousticFile.PageReader, Closeable {
        private final DataInputStream input;

        SpoolReader(Path spool) throws IOException {
            input = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(spool)));
        }

        @Override
        public AcousticTopologyPage next() throws IOException {
            int first = input.read();
            if (first < 0) return null;
            int x = first << 24 | input.readUnsignedByte() << 16 | input.readUnsignedByte() << 8 | input.readUnsignedByte();
            var key = new AcousticPageKey(x, input.readInt(), input.readInt());
            int length = input.readInt();
            if (length < AcousticPageCodec.MIN_BYTES || length > AcousticPageCodec.MAX_BYTES)
                throw PagedAcousticFile.invalid("Invalid captured acoustic page size");
            var bytes = new byte[length];
            input.readFully(bytes);
            return AcousticPageCodec.decode(key, ByteBuffer.wrap(bytes));
        }

        @Override
        public void close() throws IOException { input.close(); }
    }

    private static final class Rewrite implements PagedAcousticFile.PageReader {
        private final PagedAcousticFile source;
        private final UnaryOperator<PortalDescriptor> portals;
        private final AcousticPageValidation rooms;
        private long ordinal;
        private boolean changed;

        Rewrite(PagedAcousticFile source, UnaryOperator<PortalDescriptor> portals, AcousticPageValidation rooms) {
            this.source = source;
            this.portals = portals;
            this.rooms = rooms;
        }

        @Override
        public AcousticTopologyPage next() throws IOException {
            if (ordinal == source.descriptor().pageCount()) return null;
            long next = ordinal++;
            return source.readPage(next).transform(original -> {
                var resolved = portals.apply(original);
                changed |= !resolved.equals(original);
                return resolved;
            }, rooms == null ? null : rooms.canonicalLabels(next));
        }
    }
}

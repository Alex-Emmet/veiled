package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionPlan;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.compilation.CapturedAcousticSections;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticClassifier;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow;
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
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.UnaryOperator;

public final class PagedAcousticTopologyCompiler {
    public record Output(Path staging, Path scratch, long revision, boolean requiresNavigation, boolean requiresMatchTemplate) {}

    @FunctionalInterface
    public interface Sections {
        AcousticSectionSnapshot section(AcousticPageKey key);
    }

    private record Totals(long sections, long cells) {}
    private record EncodedPage(AcousticPageKey key, ByteBuffer bytes, int cells, List<BlockPos> doors) {}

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
            var spool = scratch.directory().resolve("capture.pages");
            Function<BlockPos, BlockState> stateAt = pos -> detachedState(bounds, sections, pos);
            var totals = classify(map, bounds, sections, stateAt, spool, checkpoint);
            var descriptor = reconcile(map, bounds, output, stateAt, spool, totals, checkpoint);
            staged = true;
            return descriptor;
        } catch (IOException | RuntimeException failure) {
            if (staged) ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(output.staging()), failure);
            if (failure instanceof UncheckedIOException io) throw io.getCause();
            throw failure;
        }
    }

    @FunctionalInterface
    public interface StagedOutput<T> {
        T open(PagedAcousticFile.Descriptor descriptor) throws IOException;
    }

    public static <T> CompletableFuture<T> compileAsync(MapDefinition map, AcousticBounds bounds, Sections sections,
            Output output, PartitionWindow window, PreparationTrace trace, Runnable checkpoint, StagedOutput<T> stagedOutput) {
        return new Classification<>(map, bounds, sections, output, window, trace, checkpoint, stagedOutput).start();
    }

    private static PagedAcousticFile.Descriptor reconcile(MapDefinition map, AcousticBounds bounds, Output output,
            Function<BlockPos, BlockState> stateAt, Path spool, Totals totals, Runnable checkpoint) throws IOException {
        var directory = spool.getParent();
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
        return descriptor;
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
        try (var scratch = PackageScratch.track(spool.getParent());
                var output = new DataOutputStream(new java.io.BufferedOutputStream(scratch.open(spool)))) {
            while (!cursor.complete()) {
                var key = advancePage(cursor, checkpoint);
                if (key == null) continue;
                var page = classifyPage(map, bounds, key, requireSection(sections, key), classifier);
                if (page == null) continue;

                writePage(output, page, stateAt);
                pageCount++;
                cells = Math.addExact(cells, page.cells());
            }
        }
        return new Totals(pageCount, cells);
    }

    private static AcousticPageKey advancePage(AcousticSectionPlan.Cursor cursor, Runnable checkpoint) {
        checkpoint.run();
        var section = cursor.advance();
        return section == null ? null : new AcousticPageKey(section.x(), section.y(), section.z());
    }

    private static EncodedPage classifyPage(MapDefinition map, AcousticBounds bounds, AcousticPageKey key,
            AcousticSectionSnapshot section, AcousticClassifier classifier) {
        var cells = new AcousticCellType[AcousticPageKey.CELL_COUNT];
        var portals = new ArrayList<PortalDescriptor>();
        var doors = new ArrayList<BlockPos>();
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
                    doors.add(portal.doorHalf() == DoubleBlockHalf.UPPER ? position.below() : position);
                portals.add(portal);
            }
        }
        if (!present) return null;
        var page = AcousticTopologyPage.classified(key, cells, portals);
        return new EncodedPage(key, AcousticPageCodec.encode(page), page.nonSolidCount(), doors);
    }

    private static void writePage(DataOutputStream output, EncodedPage page, Function<BlockPos, BlockState> stateAt) throws IOException {
        for (var door : page.doors()) PortalBoundaryCompiler.validateDoor(door, stateAt);
        var key = page.key();
        var bytes = page.bytes();
        output.writeInt(key.x());
        output.writeInt(key.y());
        output.writeInt(key.z());
        output.writeInt(bytes.remaining());
        output.write(bytes.array(), bytes.position(), bytes.remaining());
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

    private static final class Classification<T> {
        private record Input(long ordinal, AcousticPageKey key, AcousticSectionSnapshot snapshot) {}
        private record Slot(long ordinal, CompletableFuture<EncodedPage> page) {}

        private final MapDefinition map;
        private final AcousticBounds bounds;
        private final Sections sections;
        private final Output output;
        private final PartitionWindow window;
        private final PreparationTrace trace;
        private final PreparationTrace.PartitionWork work;
        private final Runnable checkpoint;
        private final AcousticSectionPlan.Cursor cursor;
        private final AcousticClassifier classifier = new AcousticClassifier();
        private final Function<BlockPos, BlockState> stateAt;
        private final StagedOutput<T> stagedOutput;
        private final CompletableFuture<T> completion = new CompletableFuture<>();
        private PartitionWindow.Reservation reservation;
        private int slots;
        private Scratch scratch;
        private PackageScratch storage;
        private Path spool;
        private DataOutputStream writer;
        private PreparationTrace.Work classificationSpan;
        private long submitted;
        private long merged;
        private long pages;
        private long cells;
        private boolean staged;

        Classification(MapDefinition map, AcousticBounds bounds, Sections sections, Output output,
                PartitionWindow window, PreparationTrace trace, Runnable checkpoint, StagedOutput<T> stagedOutput) {
            this.map = map;
            this.bounds = bounds;
            this.sections = sections;
            this.output = output;
            this.window = window;
            this.trace = trace;
            work = trace.acousticPartitions();
            this.checkpoint = checkpoint;
            this.stagedOutput = stagedOutput;
            cursor = new AcousticSectionPlan.Cursor(bounds, map.playArea());
            stateAt = pos -> detachedState(bounds, sections, pos);
        }

        CompletableFuture<T> start() {
            long requested = trace.now();
            window.reserve().whenComplete((admitted, failure) -> {
                if (failure != null) completion.completeExceptionally(failure);
                else {
                    reservation = admitted;
                    long sectionsToClassify = sections instanceof CapturedAcousticSections captured
                        ? captured.size() : cursor.totalSections();
                    slots = sectionsToClassify < 0 ? admitted.slots() : Math.clamp(sectionsToClassify, 1, admitted.slots());
                    work.admitted(trace.now() - requested, slots);
                    dispatchIo(() -> {
                        classificationSpan = trace.enterAwait(PreparationTrace.Stage.ACOUSTIC_COMPILE, requested,
                            PreparationTrace.Stage.CAPTURE, PreparationTrace.Stage.CAPTURE_ENCODING);
                        long started = trace.now();
                        try {
                            DurableFiles.createDirectories(output.scratch());
                            scratch = new Scratch(Files.createTempDirectory(output.scratch(), "acoustic-compile-"));
                            spool = scratch.directory().resolve("capture.pages");
                            storage = PackageScratch.track(spool.getParent());
                            writer = new DataOutputStream(new java.io.BufferedOutputStream(storage.open(spool)));
                        } finally {
                            work.ioRan(trace.now() - started);
                        }
                        load();
                    });
                }
            });
            return completion.copy();
        }

        private void load() throws IOException {
            long started = trace.now();
            if (cursor.complete()) {
                try {
                    writer.close();
                    writer = null;
                    storage.close();
                    storage = null;
                } finally {
                    work.ioRan(trace.now() - started);
                }
                classificationSpan.complete(pages, 0);
                classificationSpan.close();
                classificationSpan = null;
                reservation.close();
                long queued = trace.now();
                dispatch(window.cpu(), () -> finish(queued));
                return;
            }

            var inputs = new ArrayList<Input>(slots);
            try {
                for (int slot = 0; slot < slots && !cursor.complete(); slot++) {
                    var key = advancePage(cursor, checkpoint);
                    if (key == null) continue;
                    inputs.add(new Input(submitted++, key, requireSection(sections, key)));
                }
            } finally {
                work.ioRan(trace.now() - started);
            }
            if (inputs.isEmpty()) {
                dispatchIo(this::load);
                return;
            }
            var slots = new ArrayList<Slot>(inputs.size());
            for (var input : inputs) {
                CompletableFuture<EncodedPage> page;
                try {
                    long queued = trace.now();
                    page = CompletableFuture.supplyAsync(() -> classify(input, queued), window.cpu());
                } catch (RuntimeException rejected) {
                    page = CompletableFuture.failedFuture(rejected);
                }
                slots.add(new Slot(input.ordinal(), page));
            }
            var results = slots.stream().map(Slot::page).toArray(CompletableFuture<?>[]::new);
            // All slots settle before the merger inspects them in source order.
            CompletableFuture.allOf(results).whenComplete((ignored, failure) -> dispatchIo(() -> merge(slots)));
        }

        private EncodedPage classify(Input input, long queued) {
            long started = trace.now();
            long cpu = work.threadCpuNanos();
            EncodedPage page = null;
            try {
                checkpoint.run();
                page = classifyPage(map, bounds, input.key(), input.snapshot(), classifier);
                return page;
            } finally {
                work.classified(started - queued, trace.now() - started, cpu < 0 ? -1 : work.threadCpuNanos() - cpu,
                    page == null ? 0 : page.bytes().remaining());
            }
        }

        private void merge(List<Slot> slots) throws IOException {
            long started = trace.now();
            try {
                for (var slot : slots) {
                    checkpoint.run();
                    if (slot.ordinal() != merged++) throw new IllegalStateException("Out-of-order acoustic partition");
                    var page = slot.page().join();
                    if (page == null) continue;
                    writePage(writer, page, stateAt);
                    work.merged(page.bytes().remaining());
                    pages++;
                    cells = Math.addExact(cells, page.cells());
                }
                trace.compiled(slots.size());
            } finally {
                work.ioRan(trace.now() - started);
                slots.clear();
            }
            load();
        }

        private void finish(long queued) throws IOException {
            PagedAcousticFile.Descriptor descriptor;
            try (var span = trace.enter(PreparationTrace.Stage.ACOUSTIC_RECONCILIATION, queued, PreparationTrace.Stage.ACOUSTIC_COMPILE)) {
                descriptor = reconcile(map, bounds, output, stateAt, spool, new Totals(pages, cells), checkpoint);
                staged = true;
                scratch.close();
                span.complete(descriptor.pageCount(), Files.size(output.staging()));
            }
            var result = stagedOutput.open(descriptor);
            completion.complete(result);
        }

        private void dispatchIo(IoStep step) {
            long queued = trace.now();
            dispatch(window.io(), () -> {
                work.ioEntered(trace.now() - queued);
                step.run();
            });
        }

        private void dispatch(Executor executor, IoStep work) {
            try {
                executor.execute(() -> {
                    try {
                        checkpoint.run();
                        work.run();
                    } catch (Throwable failure) {
                        fail(failure);
                    }
                });
            } catch (RuntimeException rejected) {
                fail(rejected);
            }
        }

        private void fail(Throwable failure) {
            if (failure instanceof CompletionException wrapped && wrapped.getCause() != null) failure = wrapped.getCause();
            if (failure instanceof UncheckedIOException io) failure = io.getCause();
            if (writer != null) ResourceCleanup.closeAfterFailure(writer, failure);
            if (storage != null) ResourceCleanup.closeAfterFailure(storage, failure);
            if (classificationSpan != null) classificationSpan.close();
            if (scratch != null) ResourceCleanup.closeAfterFailure(scratch, failure);
            if (staged) ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(output.staging()), failure);
            reservation.close();
            completion.completeExceptionally(failure);
        }

        @FunctionalInterface
        private interface IoStep {
            void run() throws IOException;
        }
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

package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

final class AcousticPageValidation {
    private static final int CELLS = AcousticPageKey.CELL_COUNT;
    private static final int PARENTS_BYTES = CELLS * Long.BYTES;
    private static final Direction[] FORWARD = {Direction.EAST, Direction.UP, Direction.SOUTH};
    private static final long NO_ROOM = AcousticTopologyPage.NO_ROOM;

    private final PagedAcousticFile source;
    private final FileChannel parents;
    private final Runnable checkpoint;
    private final boolean includeDoorways;
    private final ByteBuffer parentBytes = ByteBuffer.allocate(Long.BYTES);

    private AcousticPageValidation(PagedAcousticFile source, FileChannel parents, Runnable checkpoint, boolean includeDoorways) {
        this.source = source;
        this.parents = parents;
        this.checkpoint = checkpoint;
        this.includeDoorways = includeDoorways;
    }

    static void validate(PagedAcousticFile source, Path scratchDirectory, Runnable checkpoint) throws IOException {
        if (source.descriptor().pageCount() == 0) return;
        withComponents(source, scratchDirectory, checkpoint, true, workspace -> {
            workspace.checkCanonicalRooms();
            return null;
        });
    }

    @FunctionalInterface
    interface RoomWork<T> {
        T run(AcousticPageValidation rooms) throws IOException;
    }

    static <T> T withComponents(PagedAcousticFile source, Path scratchDirectory, Runnable checkpoint,
            boolean includeDoorways, RoomWork<T> work) throws IOException {
        long workspaceBytes;
        try {
            workspaceBytes = Math.multiplyExact(source.descriptor().pageCount(), PARENTS_BYTES);
        } catch (ArithmeticException failure) {
            throw new InvalidAcousticArtifactException("Acoustic room validation offsets overflow", failure);
        }
        try (var reservation = PackageScratch.reserve(scratchDirectory, workspaceBytes)) {
            var scratch = Files.createTempFile(scratchDirectory, "acoustic-rooms-", ".tmp");
            try (var parents = FileChannel.open(scratch, StandardOpenOption.READ, StandardOpenOption.WRITE, StandardOpenOption.DELETE_ON_CLOSE)) {
                var validation = new AcousticPageValidation(source, parents, checkpoint, includeDoorways);
                validation.indexLocalComponents(reservation);
                validation.mergeSectionFaces();
                return work.run(validation);
            } catch (IOException | RuntimeException failure) {
                ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(scratch), failure);
                throw failure;
            }
        }
    }

    private void indexLocalComponents(PackageScratch reservation) throws IOException {
        int[] localParents = new int[CELLS];
        var bytes = ByteBuffer.allocate(PARENTS_BYTES);
        long nonSolidCells = 0;
        for (long ordinal = 0; ordinal < source.descriptor().pageCount(); ordinal++) {
            var page = readPage(ordinal);
            nonSolidCells = Math.addExact(nonSolidCells, page.nonSolidCount());

            Arrays.fill(localParents, -1);
            for (int cell = 0; cell < CELLS; cell++) {
                validateLocalDoor(page, cell);
                if (page.mediumAt(cell, includeDoorways) == null) continue;
                localParents[cell] = cell;
                for (var direction : FORWARD) {
                    int next = localNeighbor(cell, direction.getOpposite());
                    if (next >= 0 && page.canCross(cell, page, next, direction.getOpposite(), includeDoorways))
                        mergeLocal(localParents, cell, next);
                }
            }

            bytes.clear();
            for (int cell = 0; cell < CELLS; cell++)
                bytes.putLong(localParents[cell] < 0 ? NO_ROOM : cellId(ordinal, localRoot(localParents, cell)));
            PagedAcousticFile.writeFully(parents, bytes.flip(), ordinal * PARENTS_BYTES);
            reservation.wrote(PARENTS_BYTES);
        }
        if (nonSolidCells != source.descriptor().nonSolidCells())
            throw PagedAcousticFile.invalid("Acoustic aggregate count disagrees with section data");
    }

    private static void validateLocalDoor(AcousticTopologyPage page, int cell) throws IOException {
        var portal = page.portalAt(cell);
        if (portal == null || portal.kind() != PortalKind.DOOR) return;
        if (portal.doorHalf() == null) throw invalidDoor(portal);
        int other = localNeighbor(cell, portal.doorHalf() == DoubleBlockHalf.LOWER ? Direction.UP : Direction.DOWN);
        if (other >= 0) validateDoorPair(portal, page.portalAt(other));
    }

    private void mergeSectionFaces() throws IOException {
        for (long ordinal = 0; ordinal < source.descriptor().pageCount(); ordinal++) {
            var page = readPage(ordinal);
            for (var direction : FORWARD) {
                var key = page.key();
                long adjacentOrdinal = adjacentOrdinal(key, direction);
                var adjacent = adjacentOrdinal < 0 ? null : source.readPage(adjacentOrdinal);
                for (int cell = 0; cell < CELLS; cell++) {
                    if (localNeighbor(cell, direction) >= 0) continue;
                    int other = switch (direction) {
                        case EAST -> cell & ~15;
                        case UP -> cell & ~0xf00;
                        case SOUTH -> cell & ~0xf0;
                        default -> throw new AssertionError(direction);
                    };
                    if (direction == Direction.UP)
                        validateVerticalFace(page.portalAt(cell), adjacent == null ? null : adjacent.portalAt(other));
                    if (adjacent != null && page.canCross(cell, adjacent, other, direction, includeDoorways))
                        merge(cellId(ordinal, cell), cellId(adjacentOrdinal, other));
                }
            }
            var below = adjacentOrdinal(page.key(), Direction.DOWN);
            if (below < 0) {
                for (int cell = 0; cell < 256; cell++) validateVerticalFace(null, page.portalAt(cell));
            }
        }
    }

    private long adjacentOrdinal(AcousticPageKey key, Direction direction) throws IOException {
        int x = key.x() + direction.getStepX();
        int y = key.y() + direction.getStepY();
        int z = key.z() + direction.getStepZ();
        var bounds = source.descriptor().bounds();
        if (x < bounds.minX() >> 4 || x > bounds.maxX() >> 4 || y < bounds.minY() >> 4 || y > bounds.maxY() >> 4
                || z < bounds.minZ() >> 4 || z > bounds.maxZ() >> 4) return -1;
        return source.findPage(new AcousticPageKey(x, y, z));
    }

    private void checkCanonicalRooms() throws IOException {
        for (long ordinal = 0; ordinal < source.descriptor().pageCount(); ordinal++) {
            var page = readPage(ordinal);
            var labels = canonicalLabels(ordinal);
            for (int cell = 0; cell < CELLS; cell++) {
                if (labels[cell] != page.roomAt(cell))
                    throw PagedAcousticFile.invalid("Incorrect acoustic room component at " + page.key().position(cell));
            }
        }
    }

    long[] canonicalLabels(long ordinal) throws IOException {
        var roots = new long[CELLS];
        var labels = new long[CELLS];
        var localParents = PagedAcousticFile.readFully(parents, ordinal * PARENTS_BYTES, PARENTS_BYTES);
        Arrays.fill(roots, NO_ROOM);
        long firstCell = cellId(ordinal, 0);
        for (int cell = 0; cell < CELLS; cell++) {
            long parent = localParents.getLong();
            if (parent >= firstCell && parent < firstCell + CELLS) {
                int local = (int) (parent - firstCell);
                if (roots[local] == NO_ROOM) roots[local] = root(parent);
                labels[cell] = roots[local];
            } else {
                labels[cell] = parent == NO_ROOM ? NO_ROOM : root(parent);
            }
        }
        return labels;
    }

    AcousticRoomId roomAt(BlockPos position) {
        if (!source.descriptor().bounds().contains(position.getX(), position.getY(), position.getZ())) return null;
        try {
            long ordinal = source.findPage(AcousticPageKey.containing(position));
            if (ordinal < 0) return null;
            long cell = cellId(ordinal, AcousticPageKey.localCell(position));
            return readParent(cell) == NO_ROOM ? null : new AcousticRoomId(root(cell));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private AcousticTopologyPage readPage(long ordinal) throws IOException {
        checkpoint.run();
        return source.readPage(ordinal);
    }

    private static void validateVerticalFace(PortalDescriptor lower, PortalDescriptor upper) throws IOException {
        if (lower != null && lower.doorHalf() == DoubleBlockHalf.LOWER) validateDoorPair(lower, upper);
        if (upper != null && upper.doorHalf() == DoubleBlockHalf.UPPER) validateDoorPair(upper, lower);
    }

    private static void validateDoorPair(PortalDescriptor door, PortalDescriptor other) throws IOException {
        if (other == null || other.doorHalf() == null || door.doorHalf() == other.doorHalf()
                || door.referenceFace() != other.referenceFace() || door.closedPanelFace() != other.closedPanelFace()
                || door.classification() != other.classification())
            throw invalidDoor(door);
    }

    private static IOException invalidDoor(PortalDescriptor door) {
        return PagedAcousticFile.invalid("Invalid acoustic door pair at " + door.position());
    }

    private void merge(long first, long second) throws IOException {
        long firstRoot = root(first);
        long secondRoot = root(second);
        if (firstRoot != secondRoot) writeParent(Math.max(firstRoot, secondRoot), Math.min(firstRoot, secondRoot));
    }

    private long root(long cell) throws IOException {
        long root = cell;
        long next = readParent(root);
        while (next != root) {
            checkpoint.run();
            long grandparent = readParent(next);
            if (grandparent != next) writeParent(root, grandparent);
            root = next;
            next = grandparent;
        }
        return root;
    }

    private long readParent(long cell) throws IOException {
        parentBytes.clear();
        long offset = cell * Long.BYTES;
        while (parentBytes.hasRemaining()) {
            if (parents.read(parentBytes, offset + parentBytes.position()) < 0)
                throw PagedAcousticFile.invalid("Truncated acoustic room workspace");
        }
        return parentBytes.flip().getLong();
    }

    private void writeParent(long cell, long parent) throws IOException {
        parentBytes.clear().putLong(parent).flip();
        PagedAcousticFile.writeFully(parents, parentBytes, cell * Long.BYTES);
    }

    private static void mergeLocal(int[] parents, int first, int second) {
        int firstRoot = localRoot(parents, first);
        int secondRoot = localRoot(parents, second);
        parents[Math.max(firstRoot, secondRoot)] = Math.min(firstRoot, secondRoot);
    }

    private static int localRoot(int[] parents, int cell) {
        while (cell != parents[cell]) {
            parents[cell] = parents[parents[cell]];
            cell = parents[cell];
        }
        return cell;
    }

    static int localNeighbor(int cell, Direction direction) {
        int x = (cell & 15) + direction.getStepX();
        int y = (cell >> 8) + direction.getStepY();
        int z = (cell >> 4 & 15) + direction.getStepZ();
        if (((x | y | z) & ~15) != 0) return -1;
        return y << 8 | z << 4 | x;
    }

    private static long cellId(long ordinal, int cell) {
        return ordinal * CELLS + cell;
    }
}

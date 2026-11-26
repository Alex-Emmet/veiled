package net.methanium.veiled.map.navigation;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class CompiledPathPreview {
    public static final int PIECES_PER_PAGE = 24;
    public static final int MAX_PIECE_BYTES = 336;

    private CompiledPathPreview() {}

    public record Manifest(UUID id, String sourceDigest, String semanticsDigest) {
        public Manifest {
            Objects.requireNonNull(id);
            if (!sourceDigest.matches("[0-9a-f]{64}") || !semanticsDigest.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid path preview digest");
        }
    }

    public record Cell(int x, int y, int z) {
        public static final int SIZE = 64;

        public static Cell containing(Vec3 point) {
            return new Cell(axis(point.x), axis(point.y), axis(point.z));
        }

        private static int axis(double coordinate) { return (int) Math.floor(coordinate / SIZE); }
    }

    public record Piece(UUID linkId, DestinationKey destination, UUID destinationId, UUID fromId, long index, long total, int traversalId,
            List<Vec3> vertices, List<BlockPos> portals) {
        public Piece(UUID linkId, UUID fromId, long index, long total, int traversalId, List<Vec3> vertices, List<BlockPos> portals) {
            this(linkId, null, null, fromId, index, total, traversalId, vertices, portals);
        }

        public Piece(UUID linkId, DestinationKey destination, UUID fromId, long index, long total, int traversalId,
                List<Vec3> vertices, List<BlockPos> portals) {
            this(linkId, destination, null, fromId, index, total, traversalId, vertices, portals);
        }

        public Piece {
            if ((linkId == null) == (destination == null) || destination == null && destinationId != null) throw new IllegalArgumentException("Invalid preview passage identity");
            Objects.requireNonNull(fromId);
            vertices = List.copyOf(vertices);
            portals = portals.stream().map(BlockPos::immutable).toList();
            if (index < 0 || index >= total || traversalId < 1 || traversalId > 3
                    || vertices.size() < 2 || vertices.size() > 5 || portals.size() > 16
                    || vertices.stream().anyMatch(point -> !(Math.abs(point.x) <= 30_000_000
                        && Math.abs(point.y) <= 4096 && Math.abs(point.z) <= 30_000_000)))
                throw new IllegalArgumentException("Invalid path preview piece");
        }
    }

    public record Page(List<Piece> pieces, boolean more) {
        public Page {
            pieces = List.copyOf(pieces);
            if (pieces.size() > PIECES_PER_PAGE || more && pieces.size() != PIECES_PER_PAGE)
                throw new IllegalArgumentException("Invalid path preview page size");
        }
    }
}

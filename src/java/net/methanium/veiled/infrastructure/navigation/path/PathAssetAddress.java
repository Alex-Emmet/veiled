package net.methanium.veiled.infrastructure.navigation.path;

public final class PathAssetAddress {
    private static final int INDEX_BITS = 30;
    private static final long INDEX_MASK = (1L << INDEX_BITS) - 1;

    private PathAssetAddress() {}

    public static long encode(PathAssetKey key) {
        return Long.MIN_VALUE | switch (key) {
            case PathAssetKey.Catalogue ignored -> 0;
            case PathAssetKey.ConnectionChunk(var owner, var chunk) -> address(1, owner, chunk);
            case PathAssetKey.TerminalChunk(var owner, var chunk) -> address(2, owner, chunk);
            case RoadAssetKey ignored -> throw new IllegalArgumentException("Paged road asset requires an explicit address");
        };
    }

    private static long address(int kind, int owner, int chunk) {
        if (owner > INDEX_MASK || chunk > INDEX_MASK) throw new IllegalArgumentException("Path index out of range");
        return (long) kind << (2 * INDEX_BITS) | (long) owner << INDEX_BITS | chunk;
    }

    public static PathAssetKey decode(long address) {
        if (address == Long.MIN_VALUE) return new PathAssetKey.Catalogue();
        if (address >= 0) throw new IllegalArgumentException("Invalid path asset address");
        int owner = (int) (address >>> INDEX_BITS & INDEX_MASK);
        int chunk = (int) (address & INDEX_MASK);
        return switch ((int) ((address & Long.MAX_VALUE) >>> (2 * INDEX_BITS))) {
            case 1 -> new PathAssetKey.ConnectionChunk(owner, chunk);
            case 2 -> new PathAssetKey.TerminalChunk(owner, chunk);
            default -> throw new IllegalArgumentException("Invalid path asset kind");
        };
    }
}

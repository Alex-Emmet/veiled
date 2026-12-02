package net.methanium.veiled.map.cartography.model;

public record CartographyRegionBounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    public static CartographyRegionBounds of(MapWorldRegion region) {
        return new CartographyRegionBounds(region.minX(), region.minY(), region.minZ(), region.maxX(), region.maxY(), region.maxZ());
    }

    public CartographyRegionBounds union(CartographyRegionBounds other) {
        return new CartographyRegionBounds(Math.min(minX, other.minX), Math.min(minY, other.minY), Math.min(minZ, other.minZ),
            Math.max(maxX, other.maxX), Math.max(maxY, other.maxY), Math.max(maxZ, other.maxZ));
    }

    public boolean contains(double x, double y, double z) {
        return x >= minX && x < maxX && y >= minY && y < maxY && z >= minZ && z < maxZ;
    }

    public int longestAxis() {
        long width = (long) maxX - minX;
        long height = (long) maxY - minY;
        long depth = (long) maxZ - minZ;
        if (width >= height && width >= depth) return 0;
        return height >= depth ? 1 : 2;
    }

    public long twiceCenter(int axis) {
        return switch (axis) {
            case 0 -> (long) minX + maxX;
            case 1 -> (long) minY + maxY;
            default -> (long) minZ + maxZ;
        };
    }
}

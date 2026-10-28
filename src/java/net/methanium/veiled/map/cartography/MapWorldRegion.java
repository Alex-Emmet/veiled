package net.methanium.veiled.map.cartography;

public record MapWorldRegion(String id, String name, int minX, int minY, int minZ, int maxX, int maxY,
        int maxZ, int priority) {
    public MapWorldRegion(String id, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, int priority) {
        this(id, id, minX, minY, minZ, maxX, maxY, maxZ, priority);
    }
    public boolean contains(double x, double y, double z) {
        return x >= minX && x < maxX && y >= minY && y < maxY && z >= minZ && z < maxZ;
    }

    public boolean overlaps(MapWorldRegion other) {
        return minX < other.maxX && maxX > other.minX && minY < other.maxY
            && maxY > other.minY && minZ < other.maxZ && maxZ > other.minZ;
    }
}

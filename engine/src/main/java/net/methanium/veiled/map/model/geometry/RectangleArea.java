package net.methanium.veiled.map.model.geometry;

import net.methanium.veiled.map.model.position.PositionRegion;

public record RectangleArea(double minX, double minZ, double maxX, double maxZ) implements PlayArea {
    public RectangleArea { new Bounds2D(minX, minZ, maxX, maxZ); }
    public Bounds2D bounds() { return new Bounds2D(minX, minZ, maxX, maxZ); }
    public boolean contains(double x, double z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ; }
    public boolean contains(PositionRegion region) {
        return region.x() - region.radius() >= minX && region.x() + region.radius() <= maxX
            && region.z() - region.radius() >= minZ && region.z() + region.radius() <= maxZ;
    }
    public boolean intersectsChunk(int x, int z) { return x * 16.0 <= maxX && (x + 1) * 16.0 >= minX && z * 16.0 <= maxZ && (z + 1) * 16.0 >= minZ; }
    public PlayArea translated(double dx, double dz) { return new RectangleArea(minX + dx, minZ + dz, maxX + dx, maxZ + dz); }
}

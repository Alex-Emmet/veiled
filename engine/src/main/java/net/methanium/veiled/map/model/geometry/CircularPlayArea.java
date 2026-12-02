package net.methanium.veiled.map.model.geometry;

import net.methanium.veiled.map.model.position.PositionRegion;

public record CircularPlayArea(double centerX, double centerZ, double radius) implements PlayArea {
    public CircularPlayArea {
        if (!Double.isFinite(centerX) || !Double.isFinite(centerZ) || !Double.isFinite(radius)) {
            throw new IllegalArgumentException("Play area values must be finite");
        }
        if (radius <= 0.0) throw new IllegalArgumentException("Play area radius must be positive");
    }

    public boolean contains(double x, double z) {
        double dx = x - centerX;
        double dz = z - centerZ;
        return dx * dx + dz * dz <= radius * radius;
    }

    public boolean contains(PositionRegion region) {
        return contains(region.x(), region.z())
            && Math.hypot(region.x() - centerX, region.z() - centerZ) + region.radius() <= radius;
    }

    public boolean intersectsChunk(int chunkX, int chunkZ) {
        double minX = chunkX * 16.0, minZ = chunkZ * 16.0;
        double dx = Math.clamp(centerX, minX, minX + 16) - centerX;
        double dz = Math.clamp(centerZ, minZ, minZ + 16) - centerZ;
        return dx * dx + dz * dz <= radius * radius;
    }
    public Bounds2D bounds() { return new Bounds2D(centerX - radius, centerZ - radius, centerX + radius, centerZ + radius); }
    public PlayArea translated(double dx, double dz) { return new CircularPlayArea(centerX + dx, centerZ + dz, radius); }
}

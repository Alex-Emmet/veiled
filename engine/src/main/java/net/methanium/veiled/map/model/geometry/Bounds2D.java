package net.methanium.veiled.map.model.geometry;

public record Bounds2D(double minX, double minZ, double maxX, double maxZ) {
    public Bounds2D {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)
                || minX >= maxX || minZ >= maxZ) throw new IllegalArgumentException("Invalid horizontal bounds");
    }
}

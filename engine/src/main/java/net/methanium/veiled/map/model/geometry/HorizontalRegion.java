package net.methanium.veiled.map.model.geometry;

public record HorizontalRegion(double x, double z, double radius) {
    public HorizontalRegion {
        if (!Double.isFinite(x) || !Double.isFinite(z) || !Double.isFinite(radius) || radius <= 0) {
            throw new IllegalArgumentException("Horizontal region must have finite coordinates and a positive radius");
        }
    }

    public boolean contains(double pointX, double pointZ) {
        double dx = pointX - x;
        double dz = pointZ - z;
        return dx * dx + dz * dz <= radius * radius;
    }

    public boolean contains(HorizontalRegion other) {
        return Math.hypot(other.x - x, other.z - z) + other.radius <= radius;
    }
}

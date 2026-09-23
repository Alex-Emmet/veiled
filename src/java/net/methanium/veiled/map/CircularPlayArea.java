package net.methanium.veiled.map;

public record CircularPlayArea(double centerX, double centerZ, double radius) {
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
}

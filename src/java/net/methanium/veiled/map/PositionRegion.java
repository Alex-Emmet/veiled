package net.methanium.veiled.map;

public record PositionRegion(
    double x,
    double y,
    double z,

    float yaw,
    float pitch,

    double radius
) {
    public PositionRegion {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("Position coordinates must be finite");
        }
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            throw new IllegalArgumentException("Position rotation must be finite");
        }
        if (!Double.isFinite(radius) || radius <= 0.0) {
            throw new IllegalArgumentException("Position radius must be positive");
        }
    }
}

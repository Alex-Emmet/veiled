package net.methanium.veiled.position.boundary;

public record BoundaryPlane(BoundaryVector normal, double offset) {
    public BoundaryPlane {
        if (!(Math.abs(normal.squared() - 1.0) <= 4 * Math.ulp(1.0)) || !Double.isFinite(offset)) {
            throw new IllegalArgumentException("Invalid boundary plane");
        }
    }
}

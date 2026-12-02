package net.methanium.veiled.position.boundary;

public record BoundaryVector(double x, double z) {
    public static final BoundaryVector ZERO = new BoundaryVector(0, 0);

    public BoundaryVector {
        if (!Double.isFinite(x) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("Invalid boundary vector");
        }
        x = x == 0 ? 0 : x;
        z = z == 0 ? 0 : z;
    }

    public BoundaryVector add(BoundaryVector other) {
        return new BoundaryVector(x + other.x, z + other.z);
    }

    public BoundaryVector sub(BoundaryVector other) {
        return new BoundaryVector(x - other.x, z - other.z);
    }

    public BoundaryVector mul(double scale) {
        return new BoundaryVector(x * scale, z * scale);
    }

    public double dot(BoundaryVector other) {
        return x * other.x + z * other.z;
    }

    public double squared() {
        return dot(this);
    }
}

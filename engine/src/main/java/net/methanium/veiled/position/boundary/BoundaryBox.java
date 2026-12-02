package net.methanium.veiled.position.boundary;

public record BoundaryBox(double minX, double minZ, double maxX, double maxZ) {
    public BoundaryBox {
        if (!Double.isFinite(maxX - minX) || !Double.isFinite(maxZ - minZ)
                || minX >= maxX || minZ >= maxZ) {
            throw new IllegalArgumentException("Invalid boundary box");
        }
    }

    public BoundaryBox moved(BoundaryVector delta) {
        return new BoundaryBox(minX + delta.x(), minZ + delta.z(), maxX + delta.x(), maxZ + delta.z());
    }

    BoundaryBox relativeTo(BoundaryVector origin) {
        return new BoundaryBox(minX - origin.x(), minZ - origin.z(), maxX - origin.x(), maxZ - origin.z());
    }

    public double support(BoundaryVector normal) {
        return normal.x() * (normal.x() >= 0 ? maxX : minX)
            + normal.z() * (normal.z() >= 0 ? maxZ : minZ);
    }

    public boolean overlaps(BoundaryBox other) {
        return maxX > other.minX && minX < other.maxX && maxZ > other.minZ && minZ < other.maxZ;
    }
}

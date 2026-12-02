package net.methanium.veiled.map.spatial;

public record TriggerVolume(String id, double minX, double minY, double minZ,
        double maxX, double maxY, double maxZ) {
    public TriggerVolume {
        SpatialMetadata.requireId(id);
        for (double value : new double[] { minX, minY, minZ, maxX, maxY, maxZ }) {
            if (!Double.isFinite(value)) throw new IllegalArgumentException("Nonfinite volume coordinate");
        }
        if (minX >= maxX || minY >= maxY || minZ >= maxZ) throw new IllegalArgumentException("Empty trigger volume");
    }

    public boolean contains(double x, double y, double z) {
        return x >= minX && x < maxX && y >= minY && y < maxY && z >= minZ && z < maxZ;
    }
}

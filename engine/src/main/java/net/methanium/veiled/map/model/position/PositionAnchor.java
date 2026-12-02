package net.methanium.veiled.map.model.position;

public record PositionAnchor(double x, double y, double z, float yaw, float pitch) {
    public PositionAnchor {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)) throw new IllegalArgumentException("Position and facing must be finite");
    }
}

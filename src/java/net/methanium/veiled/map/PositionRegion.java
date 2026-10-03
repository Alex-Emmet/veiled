package net.methanium.veiled.map;

/** Persisted marker compatibility type. Movement uses its target; boundaries use its horizontal region. */
@com.google.gson.annotations.JsonAdapter(PositionRegionJsonAdapter.class)
public record PositionRegion(PositionTarget target) {
    public static final double DEFAULT_VERTICAL_TOLERANCE = 3.0;
    public PositionRegion { java.util.Objects.requireNonNull(target); }

    public PositionRegion(double x, double y, double z, float yaw, float pitch, double radius) {
        this(new PositionTarget(new PositionAnchor(x, y, z, yaw, pitch), radius, DEFAULT_VERTICAL_TOLERANCE));
    }

    public PositionAnchor anchor() { return target.anchor(); }
    public HorizontalRegion horizontalRegion() { return target.horizontalRegion(); }
    public double x() { return anchor().x(); }
    public double y() { return anchor().y(); }
    public double z() { return anchor().z(); }
    public float yaw() { return anchor().yaw(); }
    public float pitch() { return anchor().pitch(); }
    public double radius() { return target.horizontalRadius(); }
}

package net.methanium.veiled.map.model.position;

import net.methanium.veiled.map.model.geometry.HorizontalRegion;

public record PositionTarget(PositionAnchor anchor, double horizontalRadius, double verticalTolerance) {
    public PositionTarget {
        java.util.Objects.requireNonNull(anchor);
        if (!Double.isFinite(horizontalRadius) || horizontalRadius <= 0
                || !Double.isFinite(verticalTolerance) || verticalTolerance <= 0) throw new IllegalArgumentException("Target tolerances must be positive and finite");
    }

    public HorizontalRegion horizontalRegion() { return new HorizontalRegion(anchor.x(), anchor.z(), horizontalRadius); }

    public boolean contains(double x, double y, double z) {
        return horizontalRegion().contains(x, z) && Math.abs(y - anchor.y()) <= verticalTolerance;
    }

    public double distanceTo(double x, double y, double z) {
        double horizontal = Math.max(0, Math.hypot(x - anchor.x(), z - anchor.z()) - horizontalRadius);
        double vertical = Math.max(0, Math.abs(y - anchor.y()) - verticalTolerance);
        return Math.hypot(horizontal, vertical);
    }
}

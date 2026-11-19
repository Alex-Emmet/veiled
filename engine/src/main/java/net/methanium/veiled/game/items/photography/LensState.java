package net.methanium.veiled.game.items.photography;

public record LensState(double minimumMm, double maximumMm) {
    public LensState {
        if (!Double.isFinite(minimumMm) || !Double.isFinite(maximumMm) || minimumMm <= 0 || maximumMm < minimumMm) {
            throw new IllegalArgumentException("Invalid lens range");
        }
    }

    public double clamp(double value) { return Math.clamp(value, minimumMm, maximumMm); }
}

package net.methanium.veiled.client.photography;

import net.methanium.veiled.client.*;

/** Local, per-use-session spyglass magnification relative to vanilla. */
public final class SpyglassZoomModel {
    public static final int MIN_EIGHTHS = 2;      // 25% of vanilla magnification
    public static final int DEFAULT_EIGHTHS = 8;  // unmodified vanilla spyglass
    public static final int MAX_EIGHTHS = 12;     // 150% of vanilla magnification

    private int eighths = DEFAULT_EIGHTHS;
    private double wheelRemainder;

    public void reset() {
        eighths = DEFAULT_EIGHTHS;
        wheelRemainder = 0.0;
    }

    /** Accumulate touchpad fractions; one full wheel unit changes one zoom step. */
    public void scroll(double wheelDelta) {
        if (!Double.isFinite(wheelDelta)) return;
        wheelRemainder += Math.clamp(wheelDelta, -MAX_EIGHTHS, MAX_EIGHTHS);
        int steps = (int) wheelRemainder;
        wheelRemainder -= steps;
        eighths = Math.clamp(eighths + steps, MIN_EIGHTHS, MAX_EIGHTHS);
    }

    public float magnificationRelativeToVanilla() {
        return eighths / 8.0f;
    }
}

package net.methanium.veiled.client.locator;

import net.methanium.veiled.config.model.LocatorBarMode;

public final class LocatorMarkerScale {
    private LocatorMarkerScale() {}

    public static int size(double distance, double mapDiameter, LocatorBarMode mode) {
        if (!mode.enabled()) return 0;
        double fraction = Math.clamp(distance / Math.max(1.0, mapDiameter), 0.0, 1.0);
        double near = mode == LocatorBarMode.HEADS ? 15.0 : 11.0;
        double far = mode == LocatorBarMode.HEADS ? 8.0 : 3.0;
        return (int) Math.round(near + (far - near) * Math.pow(fraction, 0.45));
    }
}

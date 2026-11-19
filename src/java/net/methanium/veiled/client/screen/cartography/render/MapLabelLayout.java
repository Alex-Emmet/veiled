package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.client.screen.*;

public final class MapLabelLayout {
    private MapLabelLayout() {}
    static double screenScale(double canvasScale) { return Math.clamp(canvasScale, 0.75, 2.0); }
    public static double canvasScale(double canvasScale) { return screenScale(canvasScale) / canvasScale; }
}

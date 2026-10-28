package net.methanium.veiled.client.screen;

final class MapLabelLayout {
    private MapLabelLayout() {}
    static double screenScale(double canvasScale) { return Math.clamp(canvasScale, 0.75, 2.0); }
    static double canvasScale(double canvasScale) { return screenScale(canvasScale) / canvasScale; }
}

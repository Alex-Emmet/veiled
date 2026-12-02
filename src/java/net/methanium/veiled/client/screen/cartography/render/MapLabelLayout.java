package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapPoint;

public final class MapLabelLayout {
    private MapLabelLayout() {}
    static double screenScale(double canvasScale) { return Math.clamp(canvasScale, 0.75, 2.0); }
    public static double canvasScale(double canvasScale) { return screenScale(canvasScale) / canvasScale; }

    public static boolean visible(MapElement.Label label, MapPoint top, MapPoint bottom, double zoom, int width, int height) {
        double factor = canvasScale(zoom);
        var anchor = label.position();
        return zoom >= label.style().minimumZoom() && zoom <= label.style().maximumZoom()
            && anchor.x() <= bottom.x() && anchor.y() <= bottom.y()
            && anchor.x() + width * factor >= top.x() && anchor.y() + height * factor >= top.y();
    }
}

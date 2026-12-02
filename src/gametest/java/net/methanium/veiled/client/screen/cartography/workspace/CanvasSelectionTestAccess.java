package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;

public final class CanvasSelectionTestAccess {
    private CanvasSelectionTestAccess() {}
    public static String selected(MapPage page, MapPoint point, double scale) {
        var selection = new MapCanvasSelection(); selection.id(null);
        selection.select(page, point, 0, false, scale);
        return selection.id();
    }
}

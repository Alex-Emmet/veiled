package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

public record MapCanvasTransform(double originScreenX, double originScreenY, double scale, double panX, double panY) {
    private static final double MIN_SCALE = 1.0 / CartographyLimits.PAGE_DIMENSION;
    public MapCanvasTransform {
        if (!Double.isFinite(scale) || scale <= 0 || !Double.isFinite(originScreenX) || !Double.isFinite(originScreenY)
                || !Double.isFinite(panX) || !Double.isFinite(panY)) throw new IllegalArgumentException("Invalid canvas transform");
    }
    public MapPoint toScreen(MapPoint point) {
        return new MapPoint(originScreenX + panX + point.x() * scale, originScreenY + panY + point.y() * scale);
    }
    public MapPoint toCanvas(double x, double y) {
        return new MapPoint((x - originScreenX - panX) / scale, (y - originScreenY - panY) / scale);
    }
    public MapCanvasTransform pan(double dx, double dy) {
        return new MapCanvasTransform(originScreenX, originScreenY, scale, panX + dx, panY + dy);
    }
    public MapCanvasTransform zoom(double x, double y, double factor) {
        MapPoint before = toCanvas(x, y);
        double next = Math.clamp(scale * factor, MIN_SCALE, 32);
        return new MapCanvasTransform(originScreenX, originScreenY, next, x - originScreenX - before.x() * next,
            y - originScreenY - before.y() * next);
    }
    public MapCanvasTransform center(MapPoint point, double x, double y) {
        return new MapCanvasTransform(originScreenX, originScreenY, scale, x - originScreenX - point.x() * scale,
            y - originScreenY - point.y() * scale);
    }
    public static MapCanvasTransform fit(int width, int height, double left, double top, double viewportWidth, double viewportHeight) {
        double scale = Math.max(MIN_SCALE, Math.min(Math.max(1, viewportWidth) / width, Math.max(1, viewportHeight) / height));
        return new MapCanvasTransform(left, top, scale, (viewportWidth - width * scale) / 2, (viewportHeight - height * scale) / 2);
    }
}

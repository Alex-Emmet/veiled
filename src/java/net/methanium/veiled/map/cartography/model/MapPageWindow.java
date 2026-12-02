package net.methanium.veiled.map.cartography.model;

import net.methanium.veiled.map.cartography.validation.*;

public record MapPageWindow(int left, int top, int right, int bottom) {
    public MapPageWindow {
        long width = (long) right - left;
        long height = (long) bottom - top;
        if (width < 1 || height < 1 || width > CartographyLimits.PAGE_DIMENSION || height > CartographyLimits.PAGE_DIMENSION)
            throw new IllegalArgumentException("Invalid page window dimensions");
    }
    public int width() { return right - left; }
    public int height() { return bottom - top; }
    public MapPoint translate(MapPoint point) { return new MapPoint(point.x() - left, point.y() - top); }
}

package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;

import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.model.MapPageWindow;
import net.methanium.veiled.map.cartography.model.MapPoint;

final class CartographyPageBoundsController {
    enum Handle { TOP_LEFT, TOP, TOP_RIGHT, RIGHT, BOTTOM_RIGHT, BOTTOM, BOTTOM_LEFT, LEFT }
    private Handle active;
    private MapPageWindow original, preview;
    private MapPoint dragStart;
    boolean dragging() { return active != null; }
    MapPageWindow preview() { return preview; }

    boolean begin(MapPage page, MapCanvasTransform transform, double mouseX, double mouseY) {
        var corners = new MapPoint[] {new MapPoint(0, 0), new MapPoint(page.width() / 2.0, 0), new MapPoint(page.width(), 0),
            new MapPoint(page.width(), page.height() / 2.0), new MapPoint(page.width(), page.height()),
            new MapPoint(page.width() / 2.0, page.height()), new MapPoint(0, page.height()), new MapPoint(0, page.height() / 2.0)};
        double distance = 9;
        for (int i = 0; i < corners.length; i++) {
            var screen = transform.toScreen(corners[i]);
            double next = Math.hypot(screen.x() - mouseX, screen.y() - mouseY);
            if (next < distance) { distance = next; active = Handle.values()[i]; }
        }
        if (active == null) return false;
        original = preview = new MapPageWindow(0, 0, page.width(), page.height());
        dragStart = transform.toCanvas(mouseX, mouseY);
        return true;
    }

    MapPageWindow drag(MapCanvasTransform transform, double mouseX, double mouseY) {
        if (active == null) return null;
        MapPoint point = transform.toCanvas(mouseX, mouseY);
        int dx = (int) Math.round(point.x() - dragStart.x()), dy = (int) Math.round(point.y() - dragStart.y());
        int left = original.left(), top = original.top(), right = original.right(), bottom = original.bottom();
        switch (active) {
            case TOP_LEFT -> { left += dx; top += dy; }
            case TOP -> top += dy;
            case TOP_RIGHT -> { right += dx; top += dy; }
            case RIGHT -> right += dx;
            case BOTTOM_RIGHT -> { right += dx; bottom += dy; }
            case BOTTOM -> bottom += dy;
            case BOTTOM_LEFT -> { left += dx; bottom += dy; }
            case LEFT -> left += dx;
        }
        if (right - left < 1) { if (active == Handle.LEFT || active == Handle.TOP_LEFT || active == Handle.BOTTOM_LEFT) left = right - 1; else right = left + 1; }
        if (bottom - top < 1) { if (active == Handle.TOP || active == Handle.TOP_LEFT || active == Handle.TOP_RIGHT) top = bottom - 1; else bottom = top + 1; }
        long width = Math.min(CartographyLimits.PAGE_DIMENSION, (long) right - left);
        long height = Math.min(CartographyLimits.PAGE_DIMENSION, (long) bottom - top);
        if (width != (long) right - left) { if (active == Handle.LEFT || active == Handle.TOP_LEFT || active == Handle.BOTTOM_LEFT) left = right - (int) width; else right = left + (int) width; }
        if (height != (long) bottom - top) { if (active == Handle.TOP || active == Handle.TOP_LEFT || active == Handle.TOP_RIGHT) top = bottom - (int) height; else bottom = top + (int) height; }
        preview = new MapPageWindow(left, top, right, bottom);
        return preview;
    }

    MapPageWindow finish() { MapPageWindow value = preview; cancel(); return value; }
    void cancel() { active = null; original = preview = null; dragStart = null; }
}

package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;

import java.util.*;

/** Geographic handles preserve the orthogonal footprints required by the region model. */
public final class MapRegionHandles {
    public MapRegionHandles() {}
    public boolean dragging() { return dragging; }
    public void stopDragging() { dragging = false; }
    private List<MapPoint> original = List.of();
    private List<MapPoint> current = List.of();
    private MapPoint start;
    private int vertex = -1, edge = -1;
    boolean dragging;
    public void clear() { original = current = List.of(); vertex = edge = -1; dragging = false; }
    public void finish() { original = current; dragging = false; }

    public boolean begin(List<MapPoint> points, MapProjection projection, MapCanvasTransform transform, double x, double y) {
        original = current = List.copyOf(points); vertex = edge = -1; dragging = false;
        for (int i = 0; i < points.size(); i++) {
            var screen = transform.toScreen(projection.project(points.get(i).x(), points.get(i).y()));
            if (Math.hypot(screen.x() - x, screen.y() - y) <= 7) { vertex = i; break; }
        }
        if (vertex < 0) for (int i = 0; i < points.size(); i++) {
            var a = points.get(i); var b = points.get((i + 1) % points.size());
            if (distance(transform.toScreen(projection.project(a.x(), a.y())), transform.toScreen(projection.project(b.x(), b.y())), x, y) <= 5) { edge = i; break; }
        }
        if (vertex < 0 && edge < 0) return false;
        var world = projection.unproject(transform.toCanvas(x, y)); start = new MapPoint(world.x(), world.z()); dragging = true; return true;
    }
    public List<MapPoint> drag(MapProjection projection, MapCanvasTransform transform, double x, double y) {
        if (!dragging) return original;
        var world = projection.unproject(transform.toCanvas(x, y));
        double dx = Math.rint(world.x() - start.x()), dz = Math.rint(world.z() - start.y());
        var next = new ArrayList<>(original); int size = next.size();
        if (vertex >= 0) {
            int previous = Math.floorMod(vertex - 1, size), following = (vertex + 1) % size;
            var a = original.get(previous); var p = original.get(vertex); var b = original.get(following);
            var moved = new MapPoint(p.x() + dx, p.y() + dz); next.set(vertex, moved);
            next.set(previous, a.x() == p.x() ? new MapPoint(moved.x(), a.y()) : new MapPoint(a.x(), moved.y()));
            next.set(following, b.x() == p.x() ? new MapPoint(moved.x(), b.y()) : new MapPoint(b.x(), moved.y()));
        } else {
            var a = original.get(edge); int following = (edge + 1) % size; var b = original.get(following);
            boolean vertical = a.x() == b.x();
            next.set(edge, new MapPoint(a.x() + (vertical ? dx : 0), a.y() + (vertical ? 0 : dz)));
            next.set(following, new MapPoint(b.x() + (vertical ? dx : 0), b.y() + (vertical ? 0 : dz)));
        }
        if (!valid(next)) return null;
        current = List.copyOf(next); return current;
    }
    public boolean canSplit() { return edge >= 0 && original.size() + 2 <= CartographyLimits.POLYGON_VERTICES; }
    public boolean canRemove() { return vertex >= 0 && original.size() > 4; }
    public List<MapPoint> split() {
        if (!canSplit()) return null;
        var next = new ArrayList<>(original); var a = original.get(edge); var b = original.get((edge + 1) % original.size());
        next.add(edge + 1, new MapPoint((2 * a.x() + b.x()) / 3, (2 * a.y() + b.y()) / 3));
        next.add(edge + 2, new MapPoint((a.x() + 2 * b.x()) / 3, (a.y() + 2 * b.y()) / 3));
        return valid(next) ? next : null;
    }
    public List<MapPoint> remove() {
        if (!canRemove()) return null;
        var next = new ArrayList<>(original); next.remove(vertex);
        if (valid(next)) return next;
        if (original.size() < 6) return null;
        int size = original.size(), previous = Math.floorMod(vertex - 1, size), following = (vertex + 1) % size;
        var a = original.get(Math.floorMod(vertex - 2, size)); var b = original.get(previous); var end = original.get((vertex + 2) % size);
        next = new ArrayList<>(original);
        next.set(previous, a.x() == b.x() ? new MapPoint(b.x(), end.y()) : new MapPoint(end.x(), b.y()));
        next.remove(Math.max(vertex, following)); next.remove(Math.min(vertex, following));
        return valid(next) ? next : null;
    }
    private static boolean valid(List<MapPoint> points) { return MapPolygons.orthogonal(points) && MapPolygons.valid(points); }
    static double distance(MapPoint a, MapPoint b, double x, double y) {
        double dx = b.x() - a.x(), dy = b.y() - a.y(), length = dx * dx + dy * dy;
        double t = length == 0 ? 0 : Math.clamp(((x - a.x()) * dx + (y - a.y()) * dy) / length, 0, 1);
        return Math.hypot(x - a.x() - t * dx, y - a.y() - t * dy);
    }
}

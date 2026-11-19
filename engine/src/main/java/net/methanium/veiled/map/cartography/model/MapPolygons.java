package net.methanium.veiled.map.cartography.model;

import java.util.Comparator;
import java.util.List;

public final class MapPolygons {
    private MapPolygons() {}

    public static MapPoint centroid(List<MapPoint> polygon) {
        double area = 0, x = 0, y = 0;
        for (int i = 0; i < polygon.size(); i++) {
            var a = polygon.get(i); var b = polygon.get((i + 1) % polygon.size());
            double cross = a.x() * b.y() - b.x() * a.y();
            area += cross; x += (a.x() + b.x()) * cross; y += (a.y() + b.y()) * cross;
        }
        return new MapPoint(x / (3 * area), y / (3 * area));
    }

    public static MapPoint interiorPoint(List<MapPoint> polygon) {
        var center = centroid(polygon);
        if (contains(polygon, center)) return center;
        // A scanline between vertex heights cannot pass through a vertex.
        var heights = polygon.stream().map(MapPoint::y).distinct().sorted().toList();
        for (int row = 1; row < heights.size(); row++) {
            double y = heights.get(row - 1) + (heights.get(row) - heights.get(row - 1)) / 2;
            var crossings = new java.util.ArrayList<Double>();
            for (int i = 0; i < polygon.size(); i++) {
                var a = polygon.get(i); var b = polygon.get((i + 1) % polygon.size());
                if ((a.y() > y) != (b.y() > y)) crossings.add(a.x() + (y - a.y()) * (b.x() - a.x()) / (b.y() - a.y()));
            }
            crossings.sort(Double::compare);
            for (int i = 1; i < crossings.size(); i += 2) {
                var point = new MapPoint(crossings.get(i - 1) + (crossings.get(i) - crossings.get(i - 1)) / 2, y);
                if (contains(polygon, point)) return point;
            }
        }
        throw new IllegalArgumentException("Polygon has no interior");
    }

    public static boolean orthogonal(List<MapPoint> polygon) {
        for (int i = 0; i < polygon.size(); i++) {
            var a = polygon.get(i); var b = polygon.get((i + 1) % polygon.size());
            if (a.x() != b.x() && a.y() != b.y()) return false;
        }
        return true;
    }

    // Edges are included. Priority and ID resolve shared edges deterministically.
    public static boolean contains(List<MapPoint> polygon, MapPoint point) {
        boolean inside = false;
        for (int i = 0, j = polygon.size() - 1; i < polygon.size(); j = i++) {
            MapPoint a = polygon.get(j), b = polygon.get(i);
            if (onSegment(a, b, point)) return true;
            if ((a.y() > point.y()) != (b.y() > point.y())
                    && point.x() < (b.x() - a.x()) * (point.y() - a.y()) / (b.y() - a.y()) + a.x()) {
                inside = !inside;
            }
        }
        return inside;
    }

    public static MapHotspot hit(List<MapHotspot> hotspots, MapPoint point) {
        return hotspots.stream().filter(hotspot -> contains(hotspot.polygon(), point))
            .min(Comparator.comparingInt(MapHotspot::priority).reversed().thenComparing(MapHotspot::id))
            .orElse(null);
    }

    public static boolean valid(List<MapPoint> polygon) {
        if (polygon.size() < 3 || polygon.stream().distinct().count() != polygon.size()) return false;
        double area = 0;
        for (int i = 0; i < polygon.size(); i++) {
            MapPoint a = polygon.get(i), b = polygon.get((i + 1) % polygon.size());
            area += a.x() * b.y() - a.y() * b.x();
            for (int j = i + 1; j < polygon.size(); j++) {
                if (j == i + 1 || i == 0 && j == polygon.size() - 1) continue;
                MapPoint c = polygon.get(j), d = polygon.get((j + 1) % polygon.size());
                if (intersects(a, b, c, d)) return false;
            }
        }
        return Math.abs(area) > 1e-8;
    }

    private static double cross(MapPoint a, MapPoint b, MapPoint p) {
        return (b.x() - a.x()) * (p.y() - a.y()) - (b.y() - a.y()) * (p.x() - a.x());
    }

    private static boolean onSegment(MapPoint a, MapPoint b, MapPoint p) {
        return Math.abs(cross(a, b, p)) < 1e-8 && p.x() >= Math.min(a.x(), b.x())
            && p.x() <= Math.max(a.x(), b.x()) && p.y() >= Math.min(a.y(), b.y())
            && p.y() <= Math.max(a.y(), b.y());
    }

    public static boolean intersects(MapPoint a, MapPoint b, MapPoint c, MapPoint d) {
        return onSegment(a, b, c) || onSegment(a, b, d) || onSegment(c, d, a) || onSegment(c, d, b)
            || Math.signum(cross(a, b, c)) != Math.signum(cross(a, b, d))
                && Math.signum(cross(c, d, a)) != Math.signum(cross(c, d, b));
    }
}

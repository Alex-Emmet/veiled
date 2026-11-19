package net.methanium.veiled.map.model.geometry;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.map.model.position.PositionRegion;

import java.util.List;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapPolygons;

public record PolygonArea(List<MapPoint> vertices) implements PlayArea {
    public PolygonArea {
        vertices = List.copyOf(vertices);
        if (vertices.size() > 64 || vertices.stream().anyMatch(p -> !Double.isFinite(p.x()) || !Double.isFinite(p.y()))
                || !MapPolygons.valid(vertices) || !MapPolygons.orthogonal(vertices)) throw new IllegalArgumentException("Expected a simple orthogonal polygon with at most 64 vertices");
    }
    public Bounds2D bounds() {
        return new Bounds2D(vertices.stream().mapToDouble(MapPoint::x).min().orElseThrow(), vertices.stream().mapToDouble(MapPoint::y).min().orElseThrow(),
            vertices.stream().mapToDouble(MapPoint::x).max().orElseThrow(), vertices.stream().mapToDouble(MapPoint::y).max().orElseThrow());
    }
    public boolean contains(double x, double z) { return MapPolygons.contains(vertices, new MapPoint(x, z)); }
    public boolean contains(PositionRegion region) {
        if (!contains(region.x(), region.z())) return false;
        for (int i = 0; i < vertices.size(); i++) {
            var a = vertices.get(i); var b = vertices.get((i + 1) % vertices.size());
            double x = Math.clamp(region.x(), Math.min(a.x(), b.x()), Math.max(a.x(), b.x()));
            double z = Math.clamp(region.z(), Math.min(a.y(), b.y()), Math.max(a.y(), b.y()));
            if (Math.hypot(region.x() - x, region.z() - z) < region.radius()) return false;
        }
        return true;
    }
    public boolean intersectsChunk(int x, int z) {
        double left = x * 16.0, top = z * 16.0, right = left + 16, bottom = top + 16;
        var corners = List.of(new MapPoint(left, top), new MapPoint(right, top), new MapPoint(right, bottom), new MapPoint(left, bottom));
        if (corners.stream().anyMatch(p -> contains(p.x(), p.y()))) return true;
        if (vertices.stream().anyMatch(p -> p.x() >= left && p.x() <= right && p.y() >= top && p.y() <= bottom)) return true;
        for (int i = 0; i < vertices.size(); i++) for (int j = 0; j < 4; j++)
            if (MapPolygons.intersects(vertices.get(i), vertices.get((i + 1) % vertices.size()), corners.get(j), corners.get((j + 1) % 4))) return true;
        return false;
    }
    public PlayArea translated(double dx, double dz) { return new PolygonArea(vertices.stream().map(p -> new MapPoint(p.x() + dx, p.y() + dz)).toList()); }
}

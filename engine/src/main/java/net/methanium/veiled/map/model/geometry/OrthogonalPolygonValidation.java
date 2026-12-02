package net.methanium.veiled.map.model.geometry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import net.methanium.veiled.map.cartography.model.MapPoint;

final class OrthogonalPolygonValidation {
    private record Edge(int index, double fixed, double from, double to) {}
    private record Event(double x, int kind, Edge edge) {}

    private OrthogonalPolygonValidation() {}

    static boolean valid(List<MapPoint> points) {
        if (points.size() < 4) return false;
        var vertices = new HashSet<MapPoint>();
        var horizontal = new ArrayList<Edge>();
        var vertical = new ArrayList<Edge>();
        var origin = points.getFirst();
        double area = 0;
        for (int i = 0; i < points.size(); i++) {
            var a = points.get(i);
            var b = points.get((i + 1) % points.size());
            double ax = a.x() + 0.0, ay = a.y() + 0.0;
            double bx = b.x() + 0.0, by = b.y() + 0.0;
            if (!Double.isFinite(ax) || !Double.isFinite(ay) || !vertices.add(new MapPoint(ax, ay))) return false;
            if (ay == by && ax != bx) horizontal.add(new Edge(i, ay, Math.min(ax, bx), Math.max(ax, bx)));
            else if (ax == bx && ay != by) vertical.add(new Edge(i, ax, Math.min(ay, by), Math.max(ay, by)));
            else return false;
            area += (ax - origin.x()) * (by - origin.y()) - (ay - origin.y()) * (bx - origin.x());
        }
        return Double.isFinite(area) && Math.abs(area) > 1e-8
            && disjoint(horizontal, points.size()) && disjoint(vertical, points.size())
            && crossingsValid(horizontal, vertical, points.size());
    }

    private static boolean disjoint(List<Edge> edges, int count) {
        edges.sort(Comparator.comparingDouble(Edge::fixed).thenComparingDouble(Edge::from));
        Edge previous = null;
        for (var edge : edges) {
            if (previous != null && edge.fixed() == previous.fixed()
                    && (edge.from() < previous.to() || edge.from() == previous.to() && !adjacent(edge, previous, count)))
                return false;
            previous = edge;
        }
        return true;
    }

    private static boolean crossingsValid(List<Edge> horizontal, List<Edge> vertical, int count) {
        var events = new ArrayList<Event>();
        for (var edge : horizontal) {
            events.add(new Event(edge.from(), 0, edge));
            events.add(new Event(edge.to(), 2, edge));
        }
        for (var edge : vertical) events.add(new Event(edge.fixed(), 1, edge));
        events.sort(Comparator.comparingDouble(Event::x).thenComparingInt(Event::kind));

        var active = new TreeMap<Double, List<Edge>>();
        for (var event : events) {
            var edge = event.edge();
            switch (event.kind()) {
                case 0 -> active.computeIfAbsent(edge.fixed(), ignored -> new ArrayList<>(2)).add(edge);
                case 1 -> {
                    for (var crossings : active.subMap(edge.from(), true, edge.to(), true).values()) {
                        for (var crossing : crossings)
                            if (!adjacent(edge, crossing, count)) return false;
                    }
                }
                case 2 -> {
                    var line = active.get(edge.fixed());
                    line.remove(edge);
                    if (line.isEmpty()) active.remove(edge.fixed());
                }
                default -> throw new AssertionError(event.kind());
            }
        }
        return true;
    }

    private static boolean adjacent(Edge first, Edge second, int count) {
        int distance = Math.abs(first.index() - second.index());
        return distance == 1 || distance == count - 1;
    }
}

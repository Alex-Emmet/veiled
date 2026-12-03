package net.methanium.veiled.position.boundary;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.TreeMap;
import net.methanium.veiled.map.model.geometry.PolygonArea;

record BoundaryIndexedPolygon(BoundaryShape envelope, BoundarySolidIndex outside) implements BoundaryPrimitive {
    private record EdgeEvent(double z, int change) {}
    private record Span(double start, double end) {}

    static BoundaryIndexedPolygon compile(PolygonArea source, double skin) {
        var polygon = BoundaryShape.localPolygon(source, skin);
        var bounds = bounds(polygon);
        return new BoundaryIndexedPolygon(envelope(polygon, bounds), new BoundarySolidIndex(decompose(polygon.contour(), bounds)));
    }

    static BoundaryIndexedPolygon restore(BoundaryShape.LocalPolygon polygon, List<BoundaryBox> orderedSolids) {
        return new BoundaryIndexedPolygon(envelope(polygon, bounds(polygon)), BoundarySolidIndex.fromOrderedLeaves(orderedSolids));
    }

    private static BoundaryBox bounds(BoundaryShape.LocalPolygon polygon) {
        var xs = polygon.xs();
        var zs = polygon.zs();
        return new BoundaryBox(xs[0], zs[0], xs[xs.length - 1], zs[zs.length - 1]);
    }

    private static BoundaryShape envelope(BoundaryShape.LocalPolygon polygon, BoundaryBox bounds) {
        return new BoundaryShape(polygon.origin(), polygon.contour(), BoundaryShape.rectanglePlanes(bounds), List.of(), 0);
    }

    private static List<BoundaryBox> decompose(List<BoundaryVector> contour, BoundaryBox bounds) {
        var events = new TreeMap<Double, List<EdgeEvent>>();
        for (int i = 0; i < contour.size(); i++) {
            var from = contour.get(i);
            var to = contour.get((i + 1) % contour.size());
            if (from.z() != to.z()) continue;
            double min = Math.min(from.x(), to.x());
            double max = Math.max(from.x(), to.x());
            events.computeIfAbsent(min, ignored -> new ArrayList<>()).add(new EdgeEvent(from.z(), 1));
            events.computeIfAbsent(max, ignored -> new ArrayList<>()).add(new EdgeEvent(from.z(), -1));
        }

        var crossing = new TreeMap<Double, Integer>();
        var open = new LinkedHashMap<Span, Double>();
        var outside = new ArrayList<BoundaryBox>();
        for (var entry : events.entrySet()) {
            double x = entry.getKey();
            for (var event : entry.getValue()) {
                int count = crossing.getOrDefault(event.z(), 0) + event.change();
                if (count == 0) crossing.remove(event.z());
                else crossing.put(event.z(), count);
            }
            if ((crossing.size() & 1) != 0 || crossing.values().stream().anyMatch(count -> count != 1))
                throw new IllegalArgumentException("Invalid orthogonal boundary crossings");

            var gaps = new LinkedHashSet<Span>();
            if (x < bounds.maxX()) {
                var points = crossing.keySet().iterator();
                double previous = bounds.minZ();
                while (points.hasNext()) {
                    double inside = points.next();
                    if (previous < inside) gaps.add(new Span(previous, inside));
                    previous = points.next();
                }
                if (previous < bounds.maxZ()) gaps.add(new Span(previous, bounds.maxZ()));
            }
            for (var iterator = open.entrySet().iterator(); iterator.hasNext();) {
                var existing = iterator.next();
                Span gap = existing.getKey();
                if (gaps.remove(gap)) continue;
                outside.add(new BoundaryBox(existing.getValue(), gap.start(), x, gap.end()));
                iterator.remove();
            }
            for (var gap : gaps) open.put(gap, x);
        }
        return outside;
    }

    @Override
    public BoundaryVector origin() { return envelope.origin(); }

    @Override
    public List<BoundaryVector> contour() { return envelope.contour(); }

    @Override
    public long estimatedBytes() { return envelope.estimatedBytes() + outside.estimatedBytes(); }

    @Override
    public boolean contains(BoundaryBox local, double skin) {
        return envelope.contains(local, skin) && outside.query(local.minX(), local.minZ(), local.maxX(), local.maxZ())
            .stream().noneMatch(local::overlaps);
    }

    @Override
    public boolean hasPlacementClearance(BoundaryBox local, double skin) {
        return envelope.hasPlacementClearance(local, skin)
            && outside.query(local.minX() - skin, local.minZ() - skin, local.maxX() + skin, local.maxZ() + skin).isEmpty();
    }

    @Override
    public HorizontalBoundaryMath.Hit firstHit(BoundaryBox local, BoundaryVector delta, double skin) {
        var candidates = outside.querySweep(local.minX() + Math.min(0, delta.x()), local.minZ() + Math.min(0, delta.z()),
            local.maxX() + Math.max(0, delta.x()), local.maxZ() + Math.max(0, delta.z()));
        return HorizontalBoundaryMath.firstHit(local, delta, envelope.planes(), candidates, skin);
    }
}

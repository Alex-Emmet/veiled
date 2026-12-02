package net.methanium.veiled.client.boundary;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.function.Predicate;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.position.boundary.BoundaryVector;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;

record BoundaryRenderIndex(List<Loop> loops, double minY, double maxY) {
    private static final int LEAF_SIZE = 16;
    private static final int MAX_VISIBLE_WALLS = 4096;

    record Window(double minX, double minZ, double maxX, double maxZ) {
        boolean overlaps(Window other) {
            return minX <= other.maxX && maxX >= other.minX && minZ <= other.maxZ && maxZ >= other.minZ;
        }

        boolean covers(Window other) {
            return minX <= other.minX && maxX >= other.maxX && minZ <= other.minZ && maxZ >= other.maxZ;
        }

        Window expand(double distance) {
            return new Window(minX - distance, minZ - distance, maxX + distance, maxZ + distance);
        }

        static Window between(MapPoint a, MapPoint b) {
            return new Window(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.max(a.x(), b.x()), Math.max(a.y(), b.y()));
        }
    }

    static BoundaryRenderIndex build(CompiledMovementPlan plan) {
        var loops = new ArrayList<Loop>();
        var volumes = plan.volumes();
        for (var volume : volumes) {
            var contour = volume.contour();
            var local = contour.iterator();
            var origin = volume.origin();
            var first = worldPoint(origin, local.next());
            var a = first;
            var edges = new ArrayList<Edge>(contour.size());
            double perimeter = 0;
            for (int i = 0; i < contour.size(); i++) {
                var b = local.hasNext() ? worldPoint(origin, local.next()) : first;
                double length = Math.hypot(b.x() - a.x(), b.y() - a.y());
                edges.add(new Edge(a, b, Window.between(a, b), perimeter, length));
                perimeter += length;
                a = b;
            }
            if (!(perimeter > 0) || !Double.isFinite(perimeter)) throw new IllegalArgumentException("Boundary contour has no perimeter");
            var reason = volume.source().reason();
            loops.add(new Loop(volume.source().id(), Node.build(edges), perimeter,
                BoundaryMaterial.farDistance(reason), BoundaryMaterial.heightFade(reason)));
        }
        var vertical = BoundaryContour.solidWallRange(volumes);
        return new BoundaryRenderIndex(List.copyOf(loops), vertical.minY(), vertical.maxY());
    }

    private static MapPoint worldPoint(BoundaryVector origin, BoundaryVector local) {
        return new MapPoint(origin.x() + local.x(), origin.z() + local.z());
    }

    List<BoundaryContour.Wall> read(Window window, double scale) {
        if (!(scale > 0) || !Double.isFinite(scale)) throw new IllegalArgumentException("Invalid boundary texture scale");
        var walls = new ArrayList<BoundaryContour.Wall>();
        for (var source : loops) {
            int repeats = (int) Math.max(1, Math.round(source.perimeter / scale));
            boolean full = source.root.visit(window, edge -> {
                List<double[]> intervals = List.of(new double[] {0, 1});
                for (var other : loops) {
                    if (other == source) continue;
                    boolean ownsSharedFace = source.id.compareTo(other.id) < 0;
                    intervals = BoundaryContour.intersect(intervals, other.legal(edge, ownsSharedFace));
                    if (intervals.isEmpty()) return false;
                }
                for (var interval : intervals) {
                    var a = edge.point(interval[0]);
                    var b = edge.point(interval[1]);
                    if (!window.overlaps(Window.between(a, b))) continue;
                    walls.add(new BoundaryContour.Wall(a.x(), a.y(), b.x(), b.y(),
                        BoundaryContour.horizontalUv(edge.arc + interval[0] * edge.length, source.perimeter, repeats),
                        BoundaryContour.horizontalUv(edge.arc + interval[1] * edge.length, source.perimeter, repeats),
                        source.farDistance, source.heightFade));
                    if (walls.size() == MAX_VISIBLE_WALLS) return true;
                }
                return false;
            });
            if (full) break;
        }
        return List.copyOf(walls);
    }

    record Loop(String id, Node root, double perimeter, float farDistance, float heightFade) {
        private List<double[]> legal(Edge edge, boolean ownsSharedFace) {
            var search = edge.bounds.expand(BoundaryContour.EPSILON);
            if (!root.bounds.overlaps(search)) return List.of();
            var cuts = new TreeSet<>(List.of(0.0, 1.0));
            root.visit(search, candidate -> {
                BoundaryContour.addCuts(cuts, edge.a, edge.b, candidate.a, candidate.b);
                return false;
            });
            double dx = edge.b.x() - edge.a.x(), dz = edge.b.y() - edge.a.y();
            return BoundaryContour.keepIntervals(edge.a, edge.b, dx * dx + dz * dz, cuts, point -> {
                var at = Window.between(point, point);
                if (root.visit(at.expand(BoundaryContour.EPSILON),
                        candidate -> BoundaryContour.distanceToSegment(point, candidate.a, candidate.b) <= BoundaryContour.EPSILON))
                    return ownsSharedFace;
                var ray = new Window(point.x(), point.y(), Double.POSITIVE_INFINITY, point.y());
                var parity = new CrossingParity();
                boolean onEdge = root.visit(ray, candidate -> parity.crosses(candidate, point));
                return onEdge || parity.inside;
            });
        }
    }

    private static final class CrossingParity {
        private boolean inside;

        boolean crosses(Edge edge, MapPoint point) {
            var a = edge.a;
            var b = edge.b;
            double dx = b.x() - a.x(), dz = b.y() - a.y();
            if (Math.abs(dx * (point.y() - a.y()) - dz * (point.x() - a.x())) < 1e-8
                    && edge.bounds.covers(Window.between(point, point))) return true;
            if ((a.y() > point.y()) != (b.y() > point.y()) && point.x() < dx * (point.y() - a.y()) / dz + a.x())
                inside = !inside;
            return false;
        }
    }

    private record Edge(MapPoint a, MapPoint b, Window bounds, double arc, double length) {
        MapPoint point(double t) {
            return new MapPoint(BoundaryContour.lerpX(a, b, t), BoundaryContour.lerpZ(a, b, t));
        }
    }

    record Node(Window bounds, Node first, Node second, List<Edge> edges) {
        private static Node build(List<Edge> edges) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            double minX = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (var edge : edges) {
                var bounds = edge.bounds;
                minX = Math.min(minX, bounds.minX);
                minZ = Math.min(minZ, bounds.minZ);
                maxX = Math.max(maxX, bounds.maxX);
                maxZ = Math.max(maxZ, bounds.maxZ);
            }
            var bounds = new Window(minX, minZ, maxX, maxZ);
            if (edges.size() <= LEAF_SIZE) return new Node(bounds, null, null, List.copyOf(edges));

            edges.sort(maxX - minX >= maxZ - minZ
                ? Comparator.comparingDouble(edge -> edge.a.x() / 2 + edge.b.x() / 2)
                : Comparator.comparingDouble(edge -> edge.a.y() / 2 + edge.b.y() / 2));
            int middle = edges.size() / 2;
            return new Node(bounds, build(edges.subList(0, middle)), build(edges.subList(middle, edges.size())), List.of());
        }

        private boolean visit(Window window, Predicate<Edge> stop) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            if (!bounds.overlaps(window)) return false;
            if (first != null) return first.visit(window, stop) || second.visit(window, stop);
            for (var edge : edges) if (edge.bounds.overlaps(window) && stop.test(edge)) return true;
            return false;
        }
    }
}

package net.methanium.veiled.client.boundary;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Predicate;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapPolygons;
import net.methanium.veiled.position.boundary.CompiledBoundaryVolume;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.position.boundary.VerticalPolicy;

// Visible physical walls of the effective intersection: every canonical edge clipped to the other volumes' legal regions.
record BoundaryContour(List<Wall> walls, double minY, double maxY) {
    static final double EPSILON = 1.0e-6;

    // World endpoints of one visible wall piece. U counts texture repeats along its source contour.
    record Wall(double ax, double az, double bx, double bz, float u0, float u1, float farDistance, float heightFade) {}
    record VerticalRange(double minY, double maxY) {}

    BoundaryContour {
        walls = List.copyOf(walls);
    }

    static BoundaryContour of(CompiledMovementPlan plan, double worldUnitsPerRepeat) {
        if (!(worldUnitsPerRepeat > 0) || !Double.isFinite(worldUnitsPerRepeat))
            throw new IllegalArgumentException("Invalid boundary texture scale");
        var volumes = plan.volumes();
        var loops = volumes.stream().map(BoundaryContour::loop).toList();
        var vertical = solidWallRange(volumes);
        var walls = new ArrayList<Wall>();
        for (int source = 0; source < loops.size(); source++) {
            var loop = loops.get(source);
            double perimeter = 0;
            for (int edge = 0; edge < loop.size(); edge++) perimeter += length(loop.get(edge), loop.get((edge + 1) % loop.size()));
            if (!(perimeter > 0) || !Double.isFinite(perimeter)) throw new IllegalArgumentException("Boundary contour has no perimeter");
            // A whole number of repeats closes the seam without stretching one image around the map.
            int repeats = (int) Math.max(1, Math.round(perimeter / worldUnitsPerRepeat));
            var reason = volumes.get(source).source().reason();
            float farDistance = BoundaryMaterial.farDistance(reason), heightFade = BoundaryMaterial.heightFade(reason);
            double arc = 0;
            for (int edge = 0; edge < loop.size(); edge++) {
                var a = loop.get(edge);
                var b = loop.get((edge + 1) % loop.size());
                double edgeLength = length(a, b);
                List<double[]> intervals = List.of(new double[] {0, 1});
                for (int other = 0; other < loops.size(); other++) {
                    if (other == source) continue;
                    // A face shared by two volumes is drawn once, by the volume with the lower stable identity.
                    boolean ownsSharedFace = volumes.get(source).source().id().compareTo(volumes.get(other).source().id()) < 0;
                    intervals = intersect(intervals, legal(a, b, loops.get(other), ownsSharedFace));
                }
                for (var interval : intervals) {
                    walls.add(new Wall(lerpX(a, b, interval[0]), lerpZ(a, b, interval[0]), lerpX(a, b, interval[1]), lerpZ(a, b, interval[1]),
                        horizontalUv(arc + interval[0] * edgeLength, perimeter, repeats),
                        horizontalUv(arc + interval[1] * edgeLength, perimeter, repeats), farDistance, heightFade));
                }
                arc += edgeLength;
            }
        }
        return new BoundaryContour(walls, vertical.minY(), vertical.maxY());
    }

    static VerticalRange solidWallRange(List<CompiledBoundaryVolume> volumes) {
        // Recovery bands and unbounded volumes supply no physical caps.
        double minY = Double.NEGATIVE_INFINITY, maxY = Double.POSITIVE_INFINITY;
        for (var volume : volumes) {
            if (volume.source().verticalPolicy() instanceof VerticalPolicy.SolidBand band) {
                minY = Math.max(minY, band.minBodyY());
                maxY = Math.min(maxY, band.maxBodyY());
            }
        }
        return new VerticalRange(minY, maxY);
    }

    // The parameter is accumulated physical contour length, preserved when a visible portion of an edge is clipped.
    static float horizontalUv(double arcLength, double perimeter, int repeats) {
        return (float) (arcLength * repeats / perimeter);
    }

    static float verticalUv(double y, double anchorY, double worldUnitsPerRepeat) {
        return (float) ((y - anchorY) / worldUnitsPerRepeat);
    }

    private static List<MapPoint> loop(CompiledBoundaryVolume volume) {
        var origin = volume.origin();
        return volume.contour().stream().map(vertex -> new MapPoint(origin.x() + vertex.x(), origin.z() + vertex.z())).toList();
    }

    // Parameter intervals of segment AB inside a polygon; a concave polygon can yield several.
    private static List<double[]> legal(MapPoint a, MapPoint b, List<MapPoint> polygon, boolean ownsSharedFace) {
        double rx = b.x() - a.x(), rz = b.y() - a.y();
        double squared = rx * rx + rz * rz;
        var cuts = new TreeSet<Double>(List.of(0.0, 1.0));
        for (int edge = 0; edge < polygon.size(); edge++) {
            addCuts(cuts, a, b, polygon.get(edge), polygon.get((edge + 1) % polygon.size()));
        }
        return keepIntervals(a, b, squared, cuts,
            point -> onBoundary(polygon, point) ? ownsSharedFace : MapPolygons.contains(polygon, point));
    }

    static void addCuts(TreeSet<Double> cuts, MapPoint a, MapPoint b, MapPoint c, MapPoint d) {
        double rx = b.x() - a.x(), rz = b.y() - a.y();
        double sx = d.x() - c.x(), sz = d.y() - c.y();
        double denominator = rx * sz - rz * sx;
        if (denominator != 0) {
            double t = ((c.x() - a.x()) * sz - (c.y() - a.y()) * sx) / denominator;
            double u = ((c.x() - a.x()) * rz - (c.y() - a.y()) * rx) / denominator;
            if (t > 0 && t < 1 && u >= 0 && u <= 1) cuts.add(t);
        }
        // Polygon vertices on the segment bound the overlap of collinear faces.
        double t = ((c.x() - a.x()) * rx + (c.y() - a.y()) * rz) / (rx * rx + rz * rz);
        if (t > 0 && t < 1 && distance(c, lerpX(a, b, t), lerpZ(a, b, t)) <= EPSILON) cuts.add(t);
    }

    static List<double[]> keepIntervals(MapPoint a, MapPoint b, double squared, TreeSet<Double> cuts,
            Predicate<MapPoint> legal) {
        var kept = new ArrayList<double[]>();
        Double previous = null;
        double edgeLength = Math.sqrt(squared);
        for (double cut : cuts) {
            if (previous != null && (cut - previous) * edgeLength > EPSILON) {
                double middle = (previous + cut) / 2;
                var point = new MapPoint(lerpX(a, b, middle), lerpZ(a, b, middle));
                if (legal.test(point)) {
                    if (!kept.isEmpty() && kept.getLast()[1] == previous) kept.getLast()[1] = cut;
                    else kept.add(new double[] {previous, cut});
                }
            }
            previous = cut;
        }
        return kept;
    }

    static List<double[]> intersect(List<double[]> left, List<double[]> right) {
        var result = new ArrayList<double[]>();
        int i = 0, j = 0;
        while (i < left.size() && j < right.size()) {
            var l = left.get(i);
            var r = right.get(j);
            double start = Math.max(l[0], r[0]), end = Math.min(l[1], r[1]);
            if (start < end) result.add(new double[] {start, end});
            if (l[1] <= r[1]) i++;
            else j++;
        }
        return result;
    }

    private static boolean onBoundary(List<MapPoint> polygon, MapPoint point) {
        for (int edge = 0; edge < polygon.size(); edge++) {
            if (distanceToSegment(point, polygon.get(edge), polygon.get((edge + 1) % polygon.size())) <= EPSILON) return true;
        }
        return false;
    }

    static double distanceToSegment(MapPoint point, MapPoint c, MapPoint d) {
        double sx = d.x() - c.x(), sz = d.y() - c.y();
        double t = Math.clamp(((point.x() - c.x()) * sx + (point.y() - c.y()) * sz) / (sx * sx + sz * sz), 0, 1);
        return distance(point, c.x() + sx * t, c.y() + sz * t);
    }

    private static double length(MapPoint a, MapPoint b) {
        return Math.hypot(b.x() - a.x(), b.y() - a.y());
    }

    private static double distance(MapPoint point, double x, double z) {
        return Math.hypot(point.x() - x, point.y() - z);
    }

    static double lerpX(MapPoint a, MapPoint b, double t) {
        return t == 1 ? b.x() : a.x() + (b.x() - a.x()) * t;
    }

    static double lerpZ(MapPoint a, MapPoint b, double t) {
        return t == 1 ? b.y() : a.y() + (b.y() - a.y()) * t;
    }
}

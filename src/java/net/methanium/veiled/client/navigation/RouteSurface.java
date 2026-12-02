package net.methanium.veiled.client.navigation;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.Direction;

final class RouteSurface {
    static final double HALF_WIDTH = .16;
    static final double LIFT = .025;
    private static final double SECTION_LENGTH = 4;
    private static final int MAX_SECTIONS = NavigationRoute.MAX_WAYPOINTS * 4;
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final int[] BODY_INDICES = {0, 1, 4, 0, 4, 3, 1, 2, 5, 1, 5, 4};
    private static final int[] BEVEL_INDICES = {0, 1, 2};

    record Vertex(Vec3 position, double distance, float across) {}
    record Section(Vec3 origin, double start, double end, AABB bounds, int firstIndex, int indexCount,
                   int sourceSegment, double sourceStart, double sourceEnd, Orientation orientation) {}
    record Orientation(Vec3 tangent, Vec3 lateral) {}
    record Continuation(Orientation orientation, Edge start, double foldTrim, Retrace retrace) {}
    record Diagnostics(int narrowedJoins, int foldedJoins, int pinchedJoins) {}
    record Retrace(double turn, double overlap) {}

    static final class Mesh {
        private final List<Vertex> vertices;
        private final int[] indices;
        private final List<Section> sections;
        private final double[] distances;
        private final Orientation[] orientations;
        private final Continuation[] continuations;
        private final Diagnostics diagnostics;

        private Mesh(List<Vertex> vertices, int[] indices, List<Section> sections, double[] distances,
                     Orientation[] orientations, Continuation[] continuations, Diagnostics diagnostics) {
            this.vertices = List.copyOf(vertices);
            this.indices = indices;
            this.sections = List.copyOf(sections);
            this.distances = distances;
            this.orientations = orientations;
            this.continuations = continuations;
            this.diagnostics = diagnostics;
        }

        List<Vertex> vertices() { return vertices; }
        List<Section> sections() { return sections; }
        int indexCount() { return indices.length; }
        int index(int index) { return indices[index]; }
        Diagnostics diagnostics() { return diagnostics; }
        Continuation before(int index) {
            var continuation = continuations[index];
            return continuation == null ? new Continuation(orientations[index], null, 0, null) : continuation;
        }

        double visibleFrom(Section section, double progress) {
            var retrace = continuations[section.sourceSegment].retrace;
            if (retrace == null || progress >= retrace.turn) return progress;
            return retrace.turn + Math.min(retrace.overlap, retrace.turn - progress);
        }

        int firstSectionEndingAtOrAfter(double distance) {
            int low = 0;
            int high = sections.size();
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (sections.get(mid).end < distance) low = mid + 1;
                else high = mid;
            }
            return low;
        }

        double distance(int segment, double fraction) {
            if (distances.length == 0) return 0;
            int start = Math.clamp(segment, 0, distances.length - 1);
            double from = distances[start];
            double to = distances[Math.min(start + 1, distances.length - 1)];
            return from + (to - from) * fraction;
        }
    }

    record Span(int index, Vec3 from, Vec3 to, Vec3 tangent, Vec3 lateral, double length) {
        Vec3 normal() { return tangent.cross(lateral); }
    }

    record Edge(Vec3 left, Vec3 right) {
        static Edge crossSection(Vec3 center, Vec3 lateral, double width) {
            var side = lateral.scale(width);
            return new Edge(center.add(side), center.subtract(side));
        }

        Edge lerp(Edge end, double fraction) {
            return new Edge(left.lerp(end.left, fraction), right.lerp(end.right, fraction));
        }
    }

    enum JoinKind { SHARED_SEAM, PLANAR_BEVEL, FOLD, PINCHED_CUSP }
    record Join(Edge incoming, Edge outgoing, JoinKind kind, double trim) {}
    private record Body(Span span, Edge start, Edge end, Join after, double width, double startTrim) {}
    private record Slice(double fraction, Vec3 center, Edge edge) {}
    private record Patch(int index, List<SurfaceTriangle> triangles, AABB bounds) {}

    private final List<Vertex> vertices = new ArrayList<>();
    private final List<Section> sections = new ArrayList<>();
    private final IntArrayList indices = new IntArrayList();

    static Mesh build(NavigationRoute route, double base, double halfWidth) {
        return build(route, base, halfWidth, null);
    }

    static Mesh build(NavigationRoute route, double base, double halfWidth, Continuation preceding) {
        return build(RouteSupportSnapshot.approximate(route), base, halfWidth, preceding);
    }

    static Mesh build(RouteSupportSnapshot snapshot, double base, double halfWidth, Continuation preceding) {
        if (!Double.isFinite(base) || base < 0 || !Double.isFinite(halfWidth) || !(halfWidth > 0))
            throw new IllegalArgumentException("Invalid route surface parameters");

        var points = snapshot.route().waypoints();
        var distances = new double[points.size()];
        var orientations = new Orientation[points.size()];
        var continuations = new Continuation[points.size()];
        var spans = new ArrayList<Span>();
        double distance = base;
        var previous = preceding == null ? null : preceding.orientation;
        for (int i = 0; i < points.size(); i++) {
            distances[i] = distance;
            orientations[i] = previous;
            if (i + 1 == points.size()) break;
            var from = points.get(i).add(0, LIFT, 0);
            var to = points.get(i + 1).add(0, LIFT, 0);
            var delta = snapshot.route().segmentVector(i);
            double length = delta.length();
            distance += length;
            if (!Double.isFinite(distance)) throw new IllegalArgumentException("Non-finite route distance");
            if (length <= RouteJoinBuilder.POINT_EPSILON) continue;
            var tangent = delta.scale(1 / length);
            Vec3 lateral = null;
            if (previous != null && previous.tangent.dot(tangent) > RouteJoinBuilder.OPPOSING_DOT)
                lateral = transport(previous.tangent, tangent, previous.lateral);
            var upLateral = UP.cross(tangent);
            if (snapshot.support().get(i).usesWorldUp() && upLateral.lengthSqr() >= .04) {
                var support = unit(upLateral);
                if (lateral != null && lateral.dot(support) < 0) support = support.scale(-1);
                lateral = support;
            }
            if (lateral == null) lateral = arbitraryLateral(tangent);
            spans.add(new Span(i, from, to, tangent, lateral, length));
            previous = new Orientation(tangent, lateral);
        }

        var bodies = new ArrayList<Body>(spans.size());
        int repairs = 0;
        var pinches = new boolean[Math.max(0, spans.size() - 1)];
        var widths = new double[spans.size()];
        Arrays.fill(widths, halfWidth);
        while (true) {
            bodies.clear();
            Join before = null;
            for (int i = 0; i < spans.size(); i++) {
                var span = spans.get(i);
                double width = widths[i];
                Join after = i + 1 == spans.size() ? null : RouteJoinBuilder.join(span, spans.get(i + 1), Math.min(width, widths[i + 1]));
                if (after != null && pinches[i]) {
                    after = new Join(new Edge(span.to, span.to),
                        new Edge(spans.get(i + 1).from, spans.get(i + 1).from), JoinKind.PINCHED_CUSP, 0);
                }
                var start = before != null ? before.outgoing : preceding == null ? null : preceding.start;
                if (start == null) start = Edge.crossSection(span.from, span.lateral, width);
                var end = after == null ? Edge.crossSection(span.to, span.lateral, width) : after.incoming;
                double startTrim = before != null ? before.trim : preceding == null ? 0 : preceding.foldTrim;
                Retrace retrace = i == 0 && preceding != null ? preceding.retrace : null;
                if (i > 0 && retraces(spans.get(i - 1), span)) {
                    retrace = new Retrace(distances[span.index], Math.min(span.length, spans.get(i - 1).length));
                }
                bodies.add(new Body(span, start, end, after, width, startTrim));
                continuations[span.index] = new Continuation(orientations[span.index], start, startTrim, retrace);
                before = after;
            }
            var invalid = validate(bodies);
            boolean valid = true;
            for (boolean issue : invalid) valid &= !issue;
            if (valid) break;
            if (repairs > RouteJoinBuilder.MAX_REPAIR_ATTEMPTS) {
                var rejected = new ArrayList<Integer>();
                for (int i = 0; i < invalid.length; i++)
                    if (invalid[i]) rejected.add(spans.get(i / 2).index);
                throw new IllegalArgumentException("Route surface intersects at source segments " + rejected.stream().distinct().toList());
            }
            var narrow = new boolean[spans.size()];
            for (int i = 0; i < invalid.length; i++) {
                if (!invalid[i]) continue;
                int source = i / 2;
                for (int neighbor = Math.max(0, source - 1); neighbor <= Math.min(spans.size() - 1, source + 1); neighbor++)
                    narrow[neighbor] = true;
            }
            if (repairs == RouteJoinBuilder.MAX_REPAIR_ATTEMPTS) {
                for (int i = 0; i < pinches.length; i++) pinches[i] = narrow[i] || narrow[i + 1];
            } else {
                for (int i = 0; i < widths.length; i++) {
                    if (narrow[i]) widths[i] *= .5;
                }
            }
            repairs++;
        }

        var builder = new RouteSurface();
        int narrowed = 0;
        int folds = 0;
        int pinchesUsed = 0;
        for (int i = 0; i < bodies.size(); i++) {
            var body = bodies.get(i);
            var span = body.span;
            int extra = Math.max(0, MAX_SECTIONS - builder.sections.size() - 4 * (spans.size() - i));
            int parts = 1 + (int) Math.min(extra, Math.ceil(span.length / SECTION_LENGTH) - 1);
            var slices = slices(body, parts);
            for (int j = 1; j < slices.size(); j++) {
                builder.body(span, distances, slices.get(j - 1), slices.get(j));
            }

            var after = body.after;
            if (after == null) continue;
            if (widths[i] < halfWidth || widths[i + 1] < halfWidth) narrowed++;
            if (after.kind == JoinKind.PLANAR_BEVEL) {
                builder.bevel(span, distances[span.index + 1], after.incoming, after.outgoing);
            }
            if (after.kind == JoinKind.FOLD) folds++;
            if (after.kind == JoinKind.PINCHED_CUSP) pinchesUsed++;
        }
        return new Mesh(builder.vertices, builder.indices.toIntArray(),
            builder.sections, distances, orientations, continuations, new Diagnostics(narrowed, folds, pinchesUsed));
    }

    private static boolean pinched(Edge edge) {
        return edge.left.equals(edge.right);
    }

    private static boolean retraces(Span in, Span out) {
        return in.to.equals(out.from) && in.tangent.dot(out.tangent) < 0
            && in.tangent.cross(out.tangent).lengthSqr()
                <= RouteJoinBuilder.DIRECTION_EPSILON * RouteJoinBuilder.DIRECTION_EPSILON;
    }

    private static boolean[] validate(List<Body> bodies) {
        var patches = new ArrayList<Patch>(2 * bodies.size());
        int index = 0;
        for (var body : bodies) {
            var span = body.span;
            var bodyTriangles = new ArrayList<SurfaceTriangle>();
            var slices = slices(body, 1);
            for (int i = 1; i < slices.size(); i++) {
                var start = slices.get(i - 1);
                var end = slices.get(i);
                bodyTriangles.addAll(triangles(List.of(start.edge.left, start.center, start.edge.right,
                    end.edge.left, end.center, end.edge.right), BODY_INDICES));
            }
            addPatch(patches, index++, bodyTriangles);
            var after = body.after;
            if (after != null && after.kind == JoinKind.PLANAR_BEVEL) {
                addPatch(patches, index, triangles(bevelPoints(span.to, after.incoming, after.outgoing), BEVEL_INDICES));
            }
            index++;
        }

        var invalid = new boolean[index];
        if (patches.isEmpty()) return invalid;
        var total = patches.getFirst().bounds;
        for (var patch : patches) total = total.minmax(patch.bounds);
        var axis = total.getXsize() >= total.getZsize()
            ? total.getXsize() >= total.getYsize() ? Direction.Axis.X : Direction.Axis.Y
            : total.getZsize() >= total.getYsize() ? Direction.Axis.Z : Direction.Axis.Y;
        patches.sort(Comparator.comparingDouble(patch -> patch.bounds.min(axis)));
        for (int i = 0; i < patches.size(); i++) {
            var patch = patches.get(i);
            for (int a = 0; a < patch.triangles.size(); a++) {
                for (int b = a + 1; b < patch.triangles.size(); b++) {
                    if (patch.triangles.get(a).intersectsOutsideSharedEdge(patch.triangles.get(b))) invalid[patch.index] = true;
                }
            }
            for (int j = i + 1; j < patches.size(); j++) {
                var other = patches.get(j);
                if (other.bounds.min(axis) > patch.bounds.max(axis)) break;
                if (!patch.bounds.intersects(other.bounds)) continue;
                int first = Math.min(patch.index, other.index), last = Math.max(patch.index, other.index);
                if (first % 2 == 0 && last - first == 2 && retraces(bodies.get(first / 2).span, bodies.get(last / 2).span)) continue;
                for (var a : patch.triangles) {
                    for (var b : other.triangles) {
                        if (a.intersectsOutsideSharedEdge(b)) {
                            invalid[patch.index] = true;
                            invalid[other.index] = true;
                        }
                    }
                }
            }
        }
        return invalid;
    }

    private static void addPatch(List<Patch> patches, int index, List<SurfaceTriangle> triangles) {
        if (triangles.isEmpty()) return;
        var bounds = triangles.getFirst().bounds();
        for (var triangle : triangles) bounds = bounds.minmax(triangle.bounds());
        patches.add(new Patch(index, triangles, bounds.inflate(RouteJoinBuilder.POINT_EPSILON)));
    }

    private static List<SurfaceTriangle> triangles(List<Vec3> points, int[] indices) {
        var result = new ArrayList<SurfaceTriangle>();
        for (int i = 0; i < indices.length; i += 3) {
            var triangle = SurfaceTriangle.of(points.get(indices[i]), points.get(indices[i + 1]), points.get(indices[i + 2]));
            if (triangle != null) result.add(triangle);
        }
        return result;
    }

    private static Vec3 unit(Vec3 v) {
        return v.scale(1 / v.length());
    }

    private static Vec3 arbitraryLateral(Vec3 tangent) {
        return unit((Math.abs(tangent.x) <= Math.abs(tangent.y) && Math.abs(tangent.x) <= Math.abs(tangent.z)
            ? new Vec3(1, 0, 0) : Math.abs(tangent.y) <= Math.abs(tangent.z) ? UP : new Vec3(0, 0, 1)).cross(tangent));
    }

    private static Vec3 transport(Vec3 from, Vec3 to, Vec3 lateral) {
        var axis = from.cross(to);
        var rotated = lateral.add(axis.cross(lateral)).add(axis.cross(axis.cross(lateral)).scale(1 / (1 + from.dot(to))));
        return unit(rotated.subtract(to.scale(rotated.dot(to))));
    }

    private static List<Slice> slices(Body body, int parts) {
        var span = body.span;
        var result = new ArrayList<Slice>(parts + 3);
        result.add(new Slice(0, span.from, body.start));
        double first = body.startTrim / span.length;
        double last = body.after == null ? 1 : 1 - body.after.trim / span.length;
        var start = body.start;
        var end = body.end;
        if (first > 0) {
            var point = span.from.lerp(span.to, first);
            start = Edge.crossSection(point, span.lateral, body.startTrim * .25);
            result.add(new Slice(first, point, start));
        }
        if (last < 1) {
            end = Edge.crossSection(span.from.lerp(span.to, last), span.lateral, body.after.trim * .25);
        }
        Edge middle = null;
        if (first > 0 || last < 1 || pinched(start) && pinched(end)) {
            parts = Math.max(2, parts + parts % 2);
            middle = Edge.crossSection(span.from.lerp(span.to, (first + last) * .5), span.lateral, body.width);
        }
        for (int i = 1; i < parts; i++) {
            double t = i / (double) parts;
            double fraction = first + (last - first) * t;
            var point = span.from.lerp(span.to, fraction);
            var edge = middle == null ? start.lerp(end, t)
                : t <= .5 ? start.lerp(middle, 2 * t) : middle.lerp(end, 2 * t - 1);
            result.add(new Slice(fraction, point, edge));
        }
        if (last < 1) {
            result.add(new Slice(last, span.from.lerp(span.to, last), end));
        }
        result.add(new Slice(1, span.to, body.end));
        return result;
    }

    private void body(Span span, double[] distances, Slice start, Slice end) {
        double d0 = distances[span.index];
        double length = distances[span.index + 1] - d0;
        double s0 = d0 + length * start.fraction;
        double s1 = d0 + length * end.fraction;
        section(start.center, s0, s1, span.index, start.fraction, end.fraction, List.of(
            new Vertex(start.edge.left, s0, 0), new Vertex(start.center, s0, .5f), new Vertex(start.edge.right, s0, 1),
            new Vertex(end.edge.left, s1, 0), new Vertex(end.center, s1, .5f), new Vertex(end.edge.right, s1, 1)),
            new Orientation(span.tangent, span.lateral), BODY_INDICES);
    }

    private void bevel(Span span, double distance, Edge in, Edge out) {
        var center = span.to;
        var points = bevelPoints(center, in, out);
        float across = in.left.equals(out.left) ? 1 : 0;
        section(center, distance, distance, span.index, 1, 1, List.of(new Vertex(center, distance, .5f),
            new Vertex(points.get(1), distance, across), new Vertex(points.get(2), distance, across)), null, BEVEL_INDICES);
    }

    private static List<Vec3> bevelPoints(Vec3 center, Edge in, Edge out) {
        return in.left.equals(out.left) ? List.of(center, in.right, out.right) : List.of(center, out.left, in.left);
    }

    private void section(Vec3 origin, double start, double end, int sourceSegment, double sourceStart,
                         double sourceEnd, List<Vertex> points, Orientation orientation, int... triangles) {
        int first = indices.size();
        int firstVertex = vertices.size();
        for (int i = 0; i < triangles.length; i += 3) {
            var a = points.get(triangles[i]).position;
            var b = points.get(triangles[i + 1]).position;
            var c = points.get(triangles[i + 2]).position;
            if (b.subtract(a).cross(c.subtract(a)).lengthSqr() == 0) continue;
            for (int j = i; j < i + 3; j++) indices.add(firstVertex + triangles[j]);
        }
        if (indices.size() == first) return;
        var bounds = new AABB(origin, origin);
        for (var vertex : points) {
            var at = vertex.position;
            bounds = bounds.minmax(new AABB(at, at));
            vertices.add(new Vertex(at.subtract(origin), vertex.distance - start, vertex.across));
        }
        sections.add(new Section(origin, start, end, bounds, first, indices.size() - first,
            sourceSegment, sourceStart, sourceEnd, orientation));
    }
}

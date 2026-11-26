package net.methanium.veiled.client.navigation;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class RouteSurface {
    static final double HALF_WIDTH = .16;
    static final double LIFT = .025;
    private static final double SECTION_LENGTH = 4;
    private static final int MAX_SECTIONS = NavigationRoute.MAX_WAYPOINTS * 4;
    private static final double DIRECTION_EPSILON = 1e-6;
    private static final double POINT_EPSILON = 1e-8;
    private static final double OPPOSING_DOT = -.985;
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final int[] BODY_INDICES = {0, 1, 4, 0, 4, 3, 1, 2, 5, 1, 5, 4};
    private static final int[] BEVEL_INDICES = {0, 1, 2};

    record Vertex(Vec3 position, double distance, float across) {}
    record Section(Vec3 origin, double start, double end, AABB bounds, int firstIndex, int indexCount) {}
    record Orientation(Vec3 tangent, Vec3 lateral) {}
    record Continuation(Orientation orientation, Edge start) {}

    static final class Mesh {
        private final List<Vertex> vertices;
        private final int[] indices;
        private final List<Section> sections;
        private final double[] distances;
        private final Orientation[] orientations;
        private final Edge[] starts;
        final int breaks;
        final int omissions;

        private Mesh(List<Vertex> vertices, int[] indices, List<Section> sections, double[] distances,
                     Orientation[] orientations, Edge[] starts, int breaks, int omissions) {
            this.vertices = List.copyOf(vertices);
            this.indices = indices;
            this.sections = List.copyOf(sections);
            this.distances = distances;
            this.orientations = orientations;
            this.starts = starts;
            this.breaks = breaks;
            this.omissions = omissions;
        }

        List<Vertex> vertices() { return vertices; }
        List<Section> sections() { return sections; }
        int indexCount() { return indices.length; }
        int index(int index) { return indices[index]; }
        Continuation before(int index) { return new Continuation(orientations[index], starts[index]); }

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

    private record Span(int index, Vec3 from, Vec3 to, Vec3 tangent, Vec3 lateral, double length) {
        Vec3 normal() { return tangent.cross(lateral); }
    }

    private record Edge(Vec3 left, Vec3 right) {
        static Edge crossSection(Vec3 center, Vec3 lateral, double width) {
            var side = lateral.scale(width);
            return new Edge(center.add(side), center.subtract(side));
        }
    }

    private record Join(Edge incoming, Edge outgoing, boolean bevel, boolean split) {}
    private record Body(Span span, Edge start, Edge end, Join after) {}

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
        var starts = new Edge[points.size()];
        var spans = new ArrayList<Span>();
        double distance = base;
        var previous = preceding == null ? null : preceding.orientation;
        for (int i = 0; i < points.size(); i++) {
            distances[i] = distance;
            orientations[i] = previous;
            if (i + 1 == points.size()) break;
            var from = points.get(i).add(0, LIFT, 0);
            var to = points.get(i + 1).add(0, LIFT, 0);
            var delta = points.get(i + 1).subtract(points.get(i));
            double length = delta.length();
            distance += length;
            if (!Double.isFinite(distance)) throw new IllegalArgumentException("Non-finite route distance");
            if (length <= POINT_EPSILON) continue;
            var tangent = delta.scale(1 / length);
            Vec3 lateral = null;
            if (previous != null && previous.tangent.dot(tangent) > OPPOSING_DOT)
                lateral = transport(previous.tangent, tangent, previous.lateral);
            var upLateral = UP.cross(tangent);
            if (snapshot.support().get(i).usesWorldUp() && upLateral.lengthSqr() >= .04) {
                var support = unit(upLateral);
                if (lateral == null) lateral = support;
                else {
                    if (lateral.dot(support) < 0) support = support.scale(-1);
                    lateral = steer(lateral, support, tangent);
                }
            }
            if (lateral == null) lateral = arbitraryLateral(tangent);
            spans.add(new Span(i, from, to, tangent, lateral, length));
            previous = new Orientation(tangent, lateral);
        }

        var bodies = new ArrayList<Body>(spans.size());
        Join before = null;
        int breaks = 0;
        for (int i = 0; i < spans.size(); i++) {
            var span = spans.get(i);
            double width = Math.min(halfWidth, span.length * .2);
            Join after = i + 1 == spans.size() ? null : join(span, spans.get(i + 1), width);
            var start = before != null ? before.outgoing : preceding == null ? null : preceding.start;
            if (start == null) start = Edge.crossSection(span.from, span.lateral, width);
            var end = after == null ? Edge.crossSection(span.to, span.lateral, width) : after.incoming;
            bodies.add(new Body(span, start, end, after));
            starts[span.index] = start;
            if (after != null && after.split) breaks++;
            before = after;
        }

        var omitted = validate(bodies);
        var builder = new RouteSurface();
        int omissions = 0;
        for (int i = 0; i < bodies.size(); i++) {
            var body = bodies.get(i);
            var span = body.span;
            int extra = Math.max(0, MAX_SECTIONS - builder.sections.size() - 2 * (spans.size() - i));
            int parts = 1 + (int) Math.min(extra, Math.ceil(span.length / SECTION_LENGTH) - 1);
            if (omitted[2 * i]) omissions++;
            else builder.body(span, distances, body.start, body.end, parts);

            var after = body.after;
            if (after != null && after.bevel) {
                if (omitted[2 * i + 1]) omissions++;
                else builder.bevel(span.to, distances[span.index + 1], after.incoming, after.outgoing);
            }
        }
        return new Mesh(builder.vertices, builder.indices.toIntArray(),
            builder.sections, distances, orientations, starts, breaks, omissions);
    }

    private static boolean[] validate(List<Body> bodies) {
        var patches = new ArrayList<List<SurfaceTriangle>>(2 * bodies.size());
        for (var body : bodies) {
            var span = body.span;
            patches.add(triangles(List.of(body.start.left, span.from, body.start.right, body.end.left, span.to, body.end.right), BODY_INDICES));
            var after = body.after;
            patches.add(after == null || !after.bevel ? List.of() : triangles(bevelPoints(span.to, after.incoming, after.outgoing), BEVEL_INDICES));
        }

        var omitted = new boolean[patches.size()];
        for (int i = 0; i < patches.size(); i++) {
            var patch = patches.get(i);
            for (int a = 0; a < patch.size(); a++) {
                for (int b = a + 1; b < patch.size(); b++) {
                    if (patch.get(a).intersectsOutsideSharedEdge(patch.get(b))) omitted[i] = true;
                }
            }
            for (int j = Math.max(0, i - 3); j < i && !omitted[i]; j++) {
                if (omitted[j]) continue;
                // An exact retrace carries two distinct progress intervals over the same world positions.
                if (i % 2 == 0 && i - j == 2 && bodies.get(i / 2).span.tangent.dot(bodies.get(j / 2).span.tangent)
                        <= -1 + DIRECTION_EPSILON * DIRECTION_EPSILON) continue;
                for (var a : patch) {
                    for (var b : patches.get(j)) {
                        if (a.intersectsOutsideSharedEdge(b)) omitted[i] = true;
                    }
                }
            }
        }
        return omitted;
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

    private static Vec3 steer(Vec3 lateral, Vec3 support, Vec3 tangent) {
        double angle = Math.atan2(tangent.dot(lateral.cross(support)), lateral.dot(support));
        double step = Math.clamp(angle, -Math.PI / 6, Math.PI / 6);
        return lateral.scale(Math.cos(step)).add(tangent.cross(lateral).scale(Math.sin(step)));
    }

    private static Join join(Span in, Span out, double width) {
        width = Math.min(width, out.length * .2);
        var center = in.to;
        var tip = new Edge(center, center);
        if (center.distanceToSqr(out.from) > 0 || in.tangent.dot(out.tangent) <= OPPOSING_DOT)
            return new Join(tip, new Edge(out.from, out.from), false, true);

        var planeAxis = in.normal().cross(out.normal());
        if (in.normal().dot(out.normal()) > 0 && planeAxis.lengthSqr() < DIRECTION_EPSILON * DIRECTION_EPSILON
                && Math.abs(in.normal().dot(out.tangent)) < POINT_EPSILON
                && Math.abs(out.normal().dot(in.tangent)) < POINT_EPSILON) {
            var bisector = unit(in.lateral.add(out.lateral));
            double signedTurn = in.normal().dot(in.tangent.cross(out.tangent));
            double desired = width / bisector.dot(in.lateral);
            double limit = seamLimit(bisector, in, out, width);
            double miter = Math.min(desired, limit);
            if (Math.abs(signedTurn) < DIRECTION_EPSILON) {
                var seam = Edge.crossSection(center, bisector, miter);
                return new Join(seam, seam, false, false);
            }
            // Narrow both outer offsets to match the bounded inner offset. Two half-planes and one bevel partition the bend.
            var inner = center.add(bisector.scale(Math.copySign(miter, signedTurn)));
            double offset = miter * bisector.dot(in.lateral);
            var inOuter = center.subtract(in.lateral.scale(Math.copySign(offset, signedTurn)));
            var outOuter = center.subtract(out.lateral.scale(Math.copySign(offset, signedTurn)));
            return signedTurn > 0
                ? new Join(new Edge(inner, inOuter), new Edge(inner, outOuter), true, false)
                : new Join(new Edge(inOuter, inner), new Edge(outOuter, inner), true, false);
        }
        if (planeAxis.lengthSqr() >= DIRECTION_EPSILON * DIRECTION_EPSILON) {
            var direction = unit(planeAxis);
            if (direction.dot(in.lateral) < 0) direction = direction.scale(-1);
            if (direction.dot(in.lateral) >= .2 && direction.dot(out.lateral) >= .2) {
                var seam = Edge.crossSection(center, direction, seamLimit(direction, in, out, width));
                return new Join(seam, seam, false, false);
            }
        }

        // These planes have no suitably lateral seam. Taper to a point so the two planes meet only at the waypoint.
        return new Join(tip, tip, false, true);
    }

    private static double seamLimit(Vec3 direction, Span in, Span out, double width) {
        double incoming = Math.abs(in.tangent.dot(direction));
        double outgoing = Math.abs(out.tangent.dot(direction));
        return Math.min(Math.min(in.length * .25 / incoming, out.length * .25 / outgoing),
            Math.min(width / Math.abs(in.lateral.dot(direction)), width / Math.abs(out.lateral.dot(direction))));
    }

    private void body(Span span, double[] distances, Edge start, Edge end, int parts) {
        double d0 = distances[span.index];
        double d1 = distances[span.index + 1];
        Edge previous = start;
        for (int i = 0; i < parts; i++) {
            double f0 = i / (double) parts;
            double f1 = (i + 1) / (double) parts;
            Edge next = i + 1 == parts ? end : new Edge(start.left.lerp(end.left, f1), start.right.lerp(end.right, f1));
            var center = span.from.lerp(span.to, f0);
            double s0 = d0 + (d1 - d0) * f0, s1 = d0 + (d1 - d0) * f1;
            section(center, s0, s1, List.of(
                new Vertex(previous.left, s0, 0), new Vertex(center, s0, .5f), new Vertex(previous.right, s0, 1),
                new Vertex(next.left, s1, 0), new Vertex(span.from.lerp(span.to, f1), s1, .5f), new Vertex(next.right, s1, 1)),
                BODY_INDICES);
            previous = next;
        }
    }

    private void bevel(Vec3 center, double distance, Edge in, Edge out) {
        var points = bevelPoints(center, in, out);
        float across = in.left.equals(out.left) ? 1 : 0;
        section(center, distance, distance, List.of(new Vertex(center, distance, .5f),
            new Vertex(points.get(1), distance, across), new Vertex(points.get(2), distance, across)), BEVEL_INDICES);
    }

    private static List<Vec3> bevelPoints(Vec3 center, Edge in, Edge out) {
        return in.left.equals(out.left) ? List.of(center, in.right, out.right) : List.of(center, out.left, in.left);
    }

    private void section(Vec3 origin, double start, double end, List<Vertex> points, int... triangles) {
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
        sections.add(new Section(origin, start, end, bounds, first, indices.size() - first));
    }
}

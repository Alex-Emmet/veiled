package net.methanium.veiled.client.navigation;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

record SurfaceTriangle(List<Vec3> points, Vec3 normal, AABB bounds) {
    private static final double CONTACT_EPSILON = 1e-8;

    static SurfaceTriangle of(Vec3 a, Vec3 b, Vec3 c) {
        var cross = b.subtract(a).cross(c.subtract(a));
        double length = cross.length();
        if (length == 0) return null;
        return new SurfaceTriangle(List.of(a, b, c), cross.scale(1 / length), new AABB(a, b).minmax(new AABB(c, c)));
    }

    boolean intersectsOutsideSharedEdge(SurfaceTriangle other) {
        if (!bounds.inflate(CONTACT_EPSILON).intersects(other.bounds.inflate(CONTACT_EPSILON))) return false;
        var shared = new ArrayList<Vec3>(2);
        for (var point : points) {
            if (other.points.stream().anyMatch(otherPoint -> point.distanceToSqr(otherPoint)
                    <= CONTACT_EPSILON * CONTACT_EPSILON)) shared.add(point);
        }
        if (shared.size() == 3) return true;

        boolean coplanar = Math.abs(normal.dot(other.normal)) >= 1 - CONTACT_EPSILON
            && other.points.stream().allMatch(point -> Math.abs(height(point)) <= CONTACT_EPSILON);
        if (coplanar) {
            for (int edge = 0; edge < 3; edge++) {
                var a = points.get(edge);
                var b = other.points.get(edge);
                if (containsOutside(b, shared) || other.containsOutside(a, shared)) return true;
                var delta = points.get((edge + 1) % 3).subtract(a);
                for (int opposite = 0; opposite < 3; opposite++) {
                    var start = other.points.get(opposite);
                    var step = other.points.get((opposite + 1) % 3).subtract(start);
                    double denominator = normal.dot(delta.cross(step));
                    if (Math.abs(denominator) <= CONTACT_EPSILON * delta.length() * step.length()) continue;
                    var offset = start.subtract(a);
                    double t = normal.dot(offset.cross(step)) / denominator;
                    double u = normal.dot(offset.cross(delta)) / denominator;
                    if (onSegment(t) && onSegment(u) && !isShared(a.add(delta.scale(t)), shared)) return true;
                }
            }
            return false;
        }

        return clipsOutside(other, shared) || other.clipsOutside(this, shared);
    }

    private boolean clipsOutside(SurfaceTriangle other, List<Vec3> shared) {
        for (int i = 0; i < 3; i++) {
            var a = other.points.get(i);
            var b = other.points.get((i + 1) % 3);
            double da = height(a);
            double db = height(b);
            if (Math.abs(da) <= CONTACT_EPSILON && containsOutside(a, shared)) return true;
            if (Math.abs(da - db) <= CONTACT_EPSILON || Math.signum(da) == Math.signum(db)) continue;
            if (containsOutside(a.lerp(b, da / (da - db)), shared)) return true;
        }
        return false;
    }

    private double height(Vec3 point) {
        return normal.dot(point.subtract(points.getFirst()));
    }

    private boolean containsOutside(Vec3 point, List<Vec3> shared) {
        for (int i = 0; i < 3; i++) {
            var a = points.get(i);
            var edge = points.get((i + 1) % 3).subtract(a);
            if (normal.dot(edge.cross(point.subtract(a))) < -CONTACT_EPSILON * edge.length()) return false;
        }
        return !isShared(point, shared);
    }

    private static boolean isShared(Vec3 point, List<Vec3> shared) {
        if (shared.isEmpty()) return false;
        var first = shared.getFirst();
        if (shared.size() == 1) return point.distanceToSqr(first) <= CONTACT_EPSILON * CONTACT_EPSILON;
        var edge = shared.get(1).subtract(first);
        double fraction = Math.clamp(point.subtract(first).dot(edge) / edge.lengthSqr(), 0, 1);
        return point.distanceToSqr(first.add(edge.scale(fraction))) <= CONTACT_EPSILON * CONTACT_EPSILON;
    }

    private static boolean onSegment(double t) { return t >= 0 && t <= 1; }
}

package net.methanium.veiled.client.editor.navigation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.methanium.veiled.map.navigation.PathPointPlacement;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class PathEditorPicker {
    record Ray(Vec3 origin, Vec3 forward, double tolerance) {
        Vec3 at(double depth) { return origin.add(forward.scale(depth)); }
    }

    @FunctionalInterface
    interface CompiledQuery {
        void query(Vec3 from, Vec3 to, double width, Consumer<PathEditorGeometry.Entry> visit);
    }

    private record Candidate(PathEditorGeometry.Entry entry, Vec3 anchor, double depth) {}
    private static final Comparator<Candidate> ORDER = Comparator
        .comparing((Candidate candidate) -> candidate.entry().segment() != null)
        .thenComparingDouble(Candidate::depth)
        .thenComparing(candidate -> candidate.entry().segment() != null && !candidate.entry().segment().compiled())
        .thenComparing(candidate -> candidate.entry().id());
    private static final double RANGE = PathPointPlacement.RANGE;
    private static final double POINT_TOLERANCE = 1.4;
    private static final Vec3 AIM_OFFSET = new Vec3(0, PathEditorGeometry.AIM_LIFT, 0);

    private PathEditorPicker() {}

    static PathEditorHit pick(Level level, PathEditorGeometry geometry, CompiledQuery preview, Ray ray,
            Predicate<Vec3> standing, Predicate<AABB> visible) {
        var handle = pickHandle(geometry, preview, ray, location ->
            clip(level, ray.origin(), location).getType() == HitResult.Type.MISS, visible, ignored -> true);
        if (!(handle instanceof PathEditorHit.Miss)) return handle;
        return pickTerrain(level, ray, standing);
    }

    static PathEditorHit pickPoint(Level level, PathEditorGeometry geometry, Ray ray, Predicate<AABB> visible) {
        return pickHandle(geometry, null, ray, location ->
            clip(level, ray.origin(), location).getType() == HitResult.Type.MISS, visible,
            entry -> entry.hit() instanceof PathEditorHit.Point);
    }

    static PathEditorHit pickTerrain(Level level, Ray ray, Predicate<Vec3> standing) {
        var terrain = clip(level, ray.origin(), ray.at(RANGE));
        return terrain.getType() == HitResult.Type.BLOCK
            ? new PathEditorHit.Terrain(terrain.getLocation(), terrain.getDirection() == Direction.UP && standing.test(terrain.getLocation()))
            : new PathEditorHit.Miss();
    }

    static PathEditorHit pickHandle(PathEditorGeometry geometry, CompiledQuery preview, Ray ray, Predicate<Vec3> visible) {
        return pickHandle(geometry, preview, ray, visible, ignored -> true, ignored -> true);
    }

    private static PathEditorHit pickHandle(PathEditorGeometry geometry, CompiledQuery preview, Ray ray,
            Predicate<Vec3> reachable, Predicate<AABB> visible, Predicate<PathEditorGeometry.Entry> eligible) {
        var hits = new ArrayList<Candidate>();
        Consumer<PathEditorGeometry.Entry> check = entry -> {
            if (!eligible.test(entry) || !visible.test(entry.bounds())) return;

            boolean point = entry.segment() == null;
            var base = point ? entry.from() : closestOnSegment(entry.from(), entry.to(), ray);
            if (base == null) return;
            var aim = closestOnSegment(base, base.add(AIM_OFFSET), ray);
            addHit(hits, entry, base, aim, ray, point ? POINT_TOLERANCE : 1);
            if (!point) {
                var raised = closestOnSegment(entry.from().add(AIM_OFFSET), entry.to().add(AIM_OFFSET), ray);
                if (raised != null) addHit(hits, entry, raised.subtract(AIM_OFFSET), raised, ray, 1);
            }
        };
        var to = ray.at(RANGE);
        double width = POINT_TOLERANCE * ray.tolerance() * RANGE;
        geometry.query(ray.origin(), to, width, check);
        if (preview != null) preview.query(ray.origin(), to, width, check);
        hits.sort(ORDER);

        for (var hit : hits) {
            if (!reachable.test(hit.anchor())) continue;
            return hit.entry().hit();
        }
        return new PathEditorHit.Miss();
    }

    private static void addHit(ArrayList<Candidate> hits, PathEditorGeometry.Entry entry, Vec3 anchor,
            Vec3 location, Ray ray,
            double toleranceMultiplier) {
        if (location == null) return;
        double depth = location.subtract(ray.origin()).dot(ray.forward());
        if (depth < 0.1 || depth > RANGE) return;
        double radius = depth * ray.tolerance() * toleranceMultiplier;
        if (location.distanceToSqr(ray.at(depth)) <= radius * radius) hits.add(new Candidate(entry, anchor, depth));
    }

    private static Vec3 closestOnSegment(Vec3 from, Vec3 to, Ray ray) {
        Vec3 start = from.subtract(ray.origin());
        Vec3 end = to.subtract(ray.origin());
        double startDepth = start.dot(ray.forward()), endDepth = end.dot(ray.forward());
        if (Math.max(startDepth, endDepth) < 0.1 || Math.min(startDepth, endDepth) > RANGE) return null;

        if (startDepth > endDepth) {
            Vec3 previousStart = start;
            start = end;
            end = previousStart;
            double previousDepth = startDepth;
            startDepth = endDepth;
            endDepth = previousDepth;
        }
        double depthSpan = endDepth - startDepth;
        if (endDepth > RANGE) end = start.lerp(end, (RANGE - startDepth) / depthSpan);
        if (startDepth < 0.1) start = end.lerp(start, (Math.min(endDepth, RANGE) - 0.1) / (Math.min(endDepth, RANGE) - startDepth));
        startDepth = Math.max(0.1, startDepth);
        endDepth = Math.min(RANGE, endDepth);

        var projectedStart = start.scale(1 / startDepth);
        var projectedDelta = end.scale(1 / endDepth).subtract(projectedStart);
        double squaredLength = projectedDelta.lengthSqr();
        if (squaredLength < 1.0e-12) return ray.origin().add(start);
        double screenPosition = Math.clamp(ray.forward().subtract(projectedStart).dot(projectedDelta) / squaredLength, 0, 1);
        double position = screenPosition * startDepth / ((1 - screenPosition) * endDepth + screenPosition * startDepth);
        return ray.origin().add(start.lerp(end, position));
    }

    private static net.minecraft.world.phys.BlockHitResult clip(Level level, Vec3 start, Vec3 end) {
        return level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
            net.minecraft.world.phys.shapes.CollisionContext.empty()));
    }
}

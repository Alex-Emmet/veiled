package net.methanium.veiled.navigation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Tests a standing player's swept body against block collision shapes. */
public final class WalkabilityEvaluator {
    private static final double EPSILON = 0.00001;
    private final WorldCollisionAdapter world;
    private final double halfWidth;
    private final double height;

    public WalkabilityEvaluator(WorldCollisionAdapter world, double width, double height) {
        this.world = world;
        this.halfWidth = width / 2;
        this.height = height;
    }

    private AABB body(Vec3 feet) {
        return new AABB(feet.x - halfWidth, feet.y + EPSILON, feet.z - halfWidth,
            feet.x + halfWidth, feet.y + height - EPSILON, feet.z + halfWidth);
    }

    public boolean clear(AABB box) {
        return world.loaded(box) && world.collisions(box).stream().noneMatch(shape -> shape.intersects(box));
    }

    public boolean standing(Vec3 feet) {
        if (!clear(body(feet)) || !world.safeSupport(body(feet).expandTowards(0, -0.05, 0))) return false;
        AABB support = new AABB(feet.x - halfWidth, feet.y - 0.02, feet.z - halfWidth,
            feet.x + halfWidth, feet.y + EPSILON, feet.z + halfWidth);
        return world.loaded(support) && world.collisions(support).stream().anyMatch(shape ->
            Math.abs(shape.maxY - feet.y) < 0.02 && shape.intersects(support));
    }

    public List<Vec3> landings(double x, double z, double minY, double maxY) {
        AABB column = new AABB(x - halfWidth, minY - EPSILON, z - halfWidth,
            x + halfWidth, maxY + EPSILON, z + halfWidth);
        if (!world.loaded(column)) return List.of();
        return world.collisions(column).stream().map(shape -> shape.maxY).distinct()
            .filter(y -> y >= minY - EPSILON && y <= maxY + EPSILON)
            .map(y -> new Vec3(x, y, z)).filter(this::standing)
            .sorted(Comparator.comparingDouble(point -> point.y)).toList();
    }

    private boolean swept(Vec3 a, Vec3 b, Vec3 from, Vec3 to) {
        AABB bounds = body(a).minmax(body(b));
        var candidates = world.collisions(bounds, from, to);
        int steps = Math.max(1, (int) Math.ceil(a.distanceTo(b) / .25));
        for (int i = 0; i <= steps; i++) {
            AABB player = body(a.lerp(b, i / (double) steps));
            if (!world.loaded(player) || candidates.stream().anyMatch(shape -> shape.intersects(player))) return false;
        }
        return true;
    }

    /** Intermediate waypoints keep the trail above steps and jump obstacles. */
    public List<Vec3> passage(Vec3 from, Vec3 to) {
        if (!standing(to) || to.y - from.y > 1.25 || from.y - to.y > 3) return List.of();
        double upperY = Math.max(from.y, to.y);
        Vec3 raised = new Vec3(from.x, upperY, from.z);
        Vec3 across = new Vec3(to.x, upperY, to.z);
        boolean supported = true;
        for (int i = 1; i < 4; i++) {
            Vec3 sample = from.lerp(to, i / 4.0);
            if (landings(sample.x, sample.z, sample.y - 0.6, sample.y + 0.6).isEmpty()) supported = false;
        }
        if (!supported || !swept(from, raised, from, to) || !swept(raised, across, from, to) || !swept(across, to, from, to)) {
            // A standing jump can rise 1.25 blocks. Check headroom and the whole crossing.
            upperY = from.y + 1.25;
            raised = new Vec3(from.x, upperY, from.z);
            across = new Vec3(to.x, upperY, to.z);
            if (!swept(from, raised, from, to) || !swept(raised, across, from, to) || !swept(across, to, from, to)) return List.of();
        }
        List<Vec3> points = new ArrayList<>();
        if (!raised.equals(from)) points.add(raised);
        if (!across.equals(raised) && !across.equals(to)) points.add(across);
        points.add(to);
        return List.copyOf(points);
    }

    public boolean valid(NavigationRoute route, Vec3 position) {
        var points = route.waypoints();
        int nearest = 0;
        for (int i = 1; i < points.size(); i++) {
            if (position.distanceToSqr(points.get(i)) < position.distanceToSqr(points.get(nearest))) nearest = i;
        }
        for (int i = nearest; i < points.size() - 1; i++) {
            double previousY = points.get(Math.max(0, i - 1)).y;
            if (points.get(i).y <= previousY && points.get(i).y <= points.get(i + 1).y
                    && !standing(points.get(i))) return false;
            if (!swept(points.get(i), points.get(i + 1), points.get(i), points.get(i + 1))) return false;
        }
        return standing(points.getLast());
    }
}

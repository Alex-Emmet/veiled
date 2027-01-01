package net.methanium.veiled.infrastructure.navigation.geometry;

import net.methanium.veiled.spatial.navigation.NavigationMovementProfile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static net.methanium.veiled.spatial.navigation.NavigationMovementProfile.*;

/** Tests a standing player's swept body against block collision shapes. */
public final class WalkabilityEvaluator {
    public static final double STANDARD_BODY_WIDTH = BODY_WIDTH;
    public static final double STANDARD_BODY_HEIGHT = BODY_HEIGHT;
    public static final double WALK_LANDING_WINDOW = NavigationMovementProfile.WALK_LANDING_WINDOW;
    private static final double EPSILON = 0.00001;
    private static final double[] UPHILL_JUMP_DELAYS = {.35, .5, .6};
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
        return clear(body(feet)) && supported(feet);
    }

    private boolean supported(Vec3 feet) {
        if (!world.safeSupport(body(feet).expandTowards(0, -0.05, 0))) return false;
        AABB support = new AABB(feet.x - halfWidth, feet.y - 0.02, feet.z - halfWidth,
            feet.x + halfWidth, feet.y + EPSILON, feet.z + halfWidth);
        return world.loaded(support) && world.collisions(support).stream().anyMatch(shape ->
            Math.abs(shape.maxY - feet.y) < 0.02 && shape.intersects(support));
    }

    public boolean climbing(Vec3 feet) {
        return world.climbable(feet) && clear(body(feet));
    }

    public java.util.Optional<List<Vec3>> climb(Vec3 from, Vec3 to) {
        if (Math.abs(to.y - from.y) > CLIMB_HEIGHT_LIMIT || Math.hypot(to.x - from.x, to.z - from.z) > CLIMB_REACH
                || !climbing(from) && !climbing(to)) return java.util.Optional.empty();
        // Rise within the ladder before stepping onto a ledge; enter it before descending.
        Vec3 corner = new Vec3(from.x, to.y, from.z);
        Vec3 otherCorner = new Vec3(to.x, from.y, to.z);
        for (var candidate : List.of(List.of(to), List.of(corner, to), List.of(otherCorner, to))) {
            Vec3 previous = from;
            boolean valid = true;
            for (var point : candidate) {
                if (!climbSegment(previous, point)) { valid = false; break; }
                previous = point;
            }
            if (!valid) continue;
            var points = new ArrayList<Vec3>();
            previous = from;
            for (var point : candidate) {
                if (!point.equals(previous)) points.add(point);
                previous = point;
            }
            if (points.isEmpty()) points.add(to);
            return java.util.Optional.of(List.copyOf(points));
        }
        return java.util.Optional.empty();
    }

    public boolean climbSegment(Vec3 from, Vec3 to) {
        if (!swept(from, to)) return false;
        int steps = Math.max(1, (int) Math.ceil(from.distanceTo(to) / FOOT_SAMPLE_SPACING));
        for (int i = 0; i <= steps; i++) {
            Vec3 point = from.lerp(to, i / (double) steps);
            if (!world.climbable(point) && !standing(point)) return false;
        }
        return true;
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

    private boolean swept(Vec3 a, Vec3 b) {
        AABB bounds = body(a).minmax(body(b));
        var candidates = world.collisions(bounds);
        int steps = Math.max(1, (int) Math.ceil(a.distanceTo(b) / SWEEP_SAMPLE_SPACING));
        for (int i = 0; i <= steps; i++) {
            AABB player = body(a.lerp(b, i / (double) steps));
            if (!world.loaded(player) || candidates.stream().anyMatch(shape -> shape.intersects(player))) return false;
        }
        return true;
    }

    public java.util.Optional<List<Vec3>> walk(Vec3 from, Vec3 to) {
        if (!standing(from) || !standing(to) || Math.abs(to.y - from.y) > WALK_HEIGHT_LIMIT) return java.util.Optional.empty();
        int steps = Math.max(1, (int) Math.ceil(Math.hypot(to.x - from.x, to.z - from.z) / FOOT_SAMPLE_SPACING));
        var points = new ArrayList<Vec3>();
        points.add(from);
        Vec3 previous = from;
        for (int i = 1; i <= steps; i++) {
            Vec3 sample = i == steps ? to : from.lerp(to, i / (double) steps);
            var stride = stride(previous, sample);
            if (stride.isEmpty()) return java.util.Optional.empty();
            Vec3 raised = stride.get(0), across = stride.get(1), point = stride.get(2);
            appendWalkPoint(points, raised);
            appendWalkPoint(points, across);
            appendWalkPoint(points, point);
            previous = point;
        }
        if (!previous.equals(to)) return java.util.Optional.empty();
        points.removeFirst();
        if (points.isEmpty()) points.add(to);
        // Longer staircases connect through intermediate graph nodes.
        if (points.size() > 4) return java.util.Optional.empty();
        return java.util.Optional.of(List.copyOf(points));
    }

    /** One foot sample of a walk: the points raised to, moved across to and landed on. Empty if the body cannot make it. */
    public List<Vec3> stride(Vec3 previous, Vec3 sample) {
        double previousY = previous.y;
        var floor = landings(sample.x, sample.z, previousY - WALK_LANDING_WINDOW, previousY + WALK_LANDING_WINDOW).stream()
            .min(Comparator.comparingDouble(candidate -> Math.abs(candidate.y - previousY)));
        if (floor.isEmpty()) return List.of();
        Vec3 point = floor.get();
        double upperY = Math.max(previous.y, point.y);
        Vec3 raised = new Vec3(previous.x, upperY, previous.z);
        Vec3 across = new Vec3(point.x, upperY, point.z);
        // Minecraft steps up before crossing a riser, and steps down after it.
        // Sweeping a diagonal between floor heights cuts through lower slabs.
        if (!previous.equals(raised) && !swept(previous, raised)
                || !swept(raised, across)
                || !across.equals(point) && !swept(across, point)) return List.of();
        return List.of(raised, across, point);
    }

    private static void appendWalkPoint(List<Vec3> points, Vec3 point) {
        if (points.getLast().equals(point)) return;
        if (points.size() >= 2) {
            Vec3 first = points.get(points.size() - 2);
            Vec3 before = points.getLast().subtract(first);
            Vec3 after = point.subtract(points.getLast());
            if (before.cross(after).lengthSqr() < 1e-12 && before.dot(after) >= 0) points.removeLast();
        }
        points.add(point);
    }

    public java.util.Optional<List<Vec3>> jump(Vec3 from, Vec3 to) {
        double horizontal = Math.hypot(to.x - from.x, to.z - from.z);
        double heightDelta = to.y - from.y;
        if (!withinJumpEnvelope(horizontal, heightDelta) || !standing(from) || !standing(to)) return java.util.Optional.empty();
        boolean drop = heightDelta < -WALK_LANDING_WINDOW && horizontal <= WALK_REACH;
        if (drop) {
            var fall = stepOff(from, to, horizontal);
            if (fall.isPresent()) return fall;
        }
        // From shallow water, only a short climb onto higher dry ground can use the jump arc.
        if (world.wading(from) && (Math.max(Math.abs(to.x - from.x), Math.abs(to.z - from.z)) > SAMPLE_SPACING
                || heightDelta <= 0 || heightDelta > WADING_RISE || world.wading(to)))
            return java.util.Optional.empty();
        double airtime = jumpAirtime(horizontal, heightDelta);
        double initialY = jumpLaunch(airtime, heightDelta);
        if (initialY >= -EPSILON && initialY <= JUMP_LAUNCH_LIMIT) {
            var direct = jumpArc(from, to, airtime, initialY, 0);
            if (direct.isPresent()) return direct;
            if (heightDelta > WALK_LANDING_WINDOW && horizontal <= WALK_REACH) {
                for (double delay : UPHILL_JUMP_DELAYS) {
                    if (horizontal > SHORT_JUMP_HORIZONTAL_SPEED * airtime * (1 - delay)) break;
                    var raised = jumpArc(from, to, airtime, initialY, delay);
                    if (raised.isPresent()) return raised;
                }
            }
        }
        return java.util.Optional.empty();
    }

    private java.util.Optional<List<Vec3>> jumpArc(Vec3 from, Vec3 to, double airtime, double initialY, double delay) {
        int steps = 4;
        var points = new ArrayList<Vec3>(steps);
        Vec3 previous = from;
        for (int i = 1; i <= steps; i++) {
            double along = delay == 0 ? i / (double) steps : (i - 1.0) / (steps - 1);
            double t = airtime * (delay + (1 - delay) * along);
            double y = from.y + initialY * t - JUMP_GRAVITY * t * t / 2;
            var point = i == steps ? to : new Vec3(from.x + (to.x - from.x) * along, y, from.z + (to.z - from.z) * along);
            if (!clear(body(point)) || !swept(previous, point)) return java.util.Optional.empty();
            points.add(point);
            previous = point;
        }
        return java.util.Optional.of(List.copyOf(points));
    }

    private java.util.Optional<List<Vec3>> stepOff(Vec3 from, Vec3 to, double horizontal) {
        var edge = new Vec3(to.x, from.y, to.z);
        int steps = Math.max(1, (int) Math.ceil(horizontal / FOOT_SAMPLE_SPACING));
        var previous = from;
        for (int i = 1; i <= steps; i++) {
            var departure = from.lerp(edge, i / (double) steps);
            if (!swept(previous, departure)) break;
            previous = departure;
            if (standing(departure)) continue;
            // Walk clear of the ledge and fall straight down, or drift onto the landing while falling.
            if (swept(departure, edge) && swept(edge, to)) return java.util.Optional.of(List.of(edge, to));
            if (swept(departure, to)) return java.util.Optional.of(List.of(departure, to));
            break;
        }
        return java.util.Optional.empty();
    }

    /** A step between neighboring spots of equal height. Holds in both directions. */
    public boolean level(Vec3 from, Vec3 to) {
        if (from.y != to.y || !clear(body(from).minmax(body(to))) || !supported(from) || !supported(to)) return false;
        return supported(from.lerp(to, .5));
    }
}

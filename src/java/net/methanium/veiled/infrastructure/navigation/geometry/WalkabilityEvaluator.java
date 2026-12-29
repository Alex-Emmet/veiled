package net.methanium.veiled.infrastructure.navigation.geometry;

import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile.*;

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
        if (!clear(body(feet)) || !world.safeSupport(body(feet).expandTowards(0, -0.05, 0))) return false;
        AABB support = new AABB(feet.x - halfWidth, feet.y - 0.02, feet.z - halfWidth,
            feet.x + halfWidth, feet.y + EPSILON, feet.z + halfWidth);
        return world.loaded(support) && world.collisions(support).stream().anyMatch(shape ->
            Math.abs(shape.maxY - feet.y) < 0.02 && shape.intersects(support));
    }

    public boolean standingOn(Vec3 feet, double floor) {
        return Math.abs(feet.y - floor) < 0.02 && standing(feet);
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
        if (!swept(from, to, from, to)) return false;
        int steps = Math.max(1, (int) Math.ceil(from.distanceTo(to) / FOOT_SAMPLE_SPACING));
        for (int i = 0; i <= steps; i++) {
            Vec3 point = from.lerp(to, i / (double) steps);
            if (!world.climbable(point) && !standing(point)) return false;
        }
        return true;
    }

    // Climbing momentum carries an observed body briefly above the ladder top before it lands on the exit floor.
    public boolean observedClimbSegment(Vec3 from, Vec3 to) {
        if (!swept(from, to, from, to)) return false;
        boolean nearLadder = false;
        int steps = Math.max(1, (int) Math.ceil(from.distanceTo(to) / FOOT_SAMPLE_SPACING));
        for (int i = 0; i <= steps; i++) {
            Vec3 point = from.lerp(to, i / (double) steps);
            if (world.climbable(point) || world.climbable(point.subtract(0, WALK_LANDING_WINDOW, 0))) {
                nearLadder = true;
            } else if (!standing(point) && landings(point.x, point.z, point.y - WALK_LANDING_WINDOW, point.y).isEmpty()) {
                return false;
            }
        }
        return nearLadder || to.y <= from.y || !standing(from);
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
        int steps = Math.max(1, (int) Math.ceil(a.distanceTo(b) / SWEEP_SAMPLE_SPACING));
        for (int i = 0; i <= steps; i++) {
            AABB player = body(a.lerp(b, i / (double) steps));
            if (!world.loaded(player) || candidates.stream().anyMatch(shape -> shape.intersects(player))) return false;
        }
        return true;
    }

    public java.util.Optional<List<Vec3>> walk(Vec3 from, Vec3 to) {
        return walk(from, to, null);
    }

    public java.util.Optional<List<Vec3>> walk(Vec3 from, Vec3 to, List<Vec3> verifiedEnds) {
        if (!standing(from) || !standing(to) || Math.abs(to.y - from.y) > WALK_HEIGHT_LIMIT) return java.util.Optional.empty();
        int steps = Math.max(1, (int) Math.ceil(Math.hypot(to.x - from.x, to.z - from.z) / FOOT_SAMPLE_SPACING));
        var points = new ArrayList<Vec3>();
        points.add(from);
        Vec3 previous = from;
        for (int i = 1; i <= steps; i++) {
            Vec3 sample = i == steps ? to : from.lerp(to, i / (double) steps);
            var stride = stride(previous, sample, from, to);
            if (stride.isEmpty()) return java.util.Optional.empty();
            Vec3 raised = stride.get(0), across = stride.get(1), point = stride.get(2);
            if (verifiedEnds != null) {
                if (!previous.equals(raised)) verifiedEnds.add(raised);
                if (!raised.equals(across)) verifiedEnds.add(across);
                if (!across.equals(point)) verifiedEnds.add(point);
            }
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
    public List<Vec3> stride(Vec3 previous, Vec3 sample, Vec3 from, Vec3 to) {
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
        if (!previous.equals(raised) && !swept(previous, raised, from, to)
                || !swept(raised, across, from, to)
                || !across.equals(point) && !swept(across, point, from, to)) return List.of();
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
        double airtime = jumpAirtime(horizontal);
        double initialY = jumpLaunch(airtime, heightDelta);
        if (initialY >= 0 && initialY <= JUMP_LAUNCH_LIMIT) {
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
        if (heightDelta >= -STEP_OFF_DROP && heightDelta < -WALK_LANDING_WINDOW && horizontal <= WALK_REACH)
            return stepOff(from, to, horizontal);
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
            if (!clear(body(point)) || !swept(previous, point, from, to)) return java.util.Optional.empty();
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
            if (!swept(previous, departure, from, to)) break;
            previous = departure;
            if (standing(departure)) continue;
            if (swept(departure, to, from, to)) return java.util.Optional.of(List.of(departure, to));
            break;
        }
        return java.util.Optional.empty();
    }

    /** @deprecated Use the traversal-specific validators. Kept for older integrations. */
    @Deprecated
    public List<Vec3> passage(Vec3 from, Vec3 to) {
        var validated = walk(from, to).or(() -> jump(from, to));
        if (validated.isPresent()) return validated.get();
        if (!standing(to) || to.y - from.y > 1.25 || from.y - to.y > 3) return List.of();
        double height = from.y + 1.25;
        Vec3 raised = new Vec3(from.x, height, from.z);
        Vec3 across = new Vec3(to.x, height, to.z);
        if (!swept(from, raised, from, to) || !swept(raised, across, from, to) || !swept(across, to, from, to)) return List.of();
        var points = new ArrayList<Vec3>();
        points.add(raised);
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
            var traversal = route.segments().get(i);
            if (traversal == TraversalType.CLIMB) {
                if (!climbSegment(points.get(i), points.get(i + 1))) return false;
                continue;
            }
            if (traversal == TraversalType.JUMP) {
                if (!clear(body(points.get(i + 1)))) return false;
                continue;
            }
            double previousY = points.get(Math.max(0, i - 1)).y;
            if (points.get(i).y <= previousY && points.get(i).y <= points.get(i + 1).y
                    && !standing(points.get(i))) return false;
            if (!swept(points.get(i), points.get(i + 1), points.get(i), points.get(i + 1))) return false;
        }
        return standing(points.getLast());
    }
}

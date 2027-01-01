package net.methanium.veiled.infrastructure.navigation.display;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.methanium.veiled.spatial.navigation.NavigationMovementProfile;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A display route raised above the ground. It is fixed in the world, and drops and jumps turn at right angles. */
public final class GuidanceLine {
    /** Blocks between the ground and the line where nothing is in the way: one block above the player's head. */
    public static final double HEIGHT = NavigationMovementProfile.BODY_HEIGHT + 1;
    public static final double HALF_WIDTH = .055;

    // Room kept around the line, so it runs clear of edges and ceilings.
    private static final double CLEARANCE = .16;
    // Under a ceiling too low to pass over the head, the line runs at chest height instead of across the view.
    private static final double CHEST_HEIGHT = 1.2;
    private static final double LOWEST = .4;
    private static final double DIP_SLOPE = .5;
    private static final double CEILING_GAP = .05;
    private static final double STEP_HEIGHT = .6;
    private static final double SPACING = .5;
    private static final double EDGE_SPACING = .125;
    private static final double EPSILON = 1e-6;

    /** {@code distance} is the display distance and {@code along} the length of the line up to here. */
    public record Knot(Vec3 ground, Vec3 point, double distance, double along) {}
    private record Sample(Vec3 ground, double distance, boolean corner) {}

    private final List<Knot> knots;

    private GuidanceLine(List<Knot> knots) { this.knots = List.copyOf(knots); }

    public List<Knot> knots() { return knots; }

    public static GuidanceLine raise(DisplayRoute display, WorldCollisionAdapter world) {
        var samples = samples(corners(display, world));
        var heights = new double[samples.size()];
        java.util.Arrays.fill(heights, HEIGHT);
        for (int i = 1; i < heights.length; i++) {
            var from = samples.get(i - 1).ground();
            var to = samples.get(i).ground();
            if (to.subtract(from).horizontalDistance() < EPSILON) continue;
            double height = clearHeight(from, to, world);
            heights[i - 1] = Math.min(heights[i - 1], height);
            heights[i] = Math.min(heights[i], height);
        }
        for (int i = 1; i < heights.length; i++) heights[i] = Math.min(heights[i], heights[i - 1] + dip(samples, i));
        for (int i = heights.length - 1; i > 0; i--) heights[i - 1] = Math.min(heights[i - 1], heights[i] + dip(samples, i));

        var knots = new ArrayList<Knot>();
        double along = display.startDistance();
        for (int i = 0; i < heights.length; i++) {
            var sample = samples.get(i);
            if (!sample.corner() && Math.abs(heights[i - 1] + heights[i + 1] - 2 * heights[i]) < EPSILON) continue;
            var point = sample.ground().add(0, heights[i], 0);
            if (!knots.isEmpty()) {
                double length = knots.getLast().point().distanceTo(point);
                if (length < EPSILON) continue;
                along += length;
            }
            knots.add(new Knot(sample.ground(), point, sample.distance(), along));
        }
        return new GuidanceLine(knots);
    }

    /** How much the line may rise between a sample and the one before it, so it slopes down to a doorway and back up. */
    private static double dip(List<Sample> samples, int index) {
        return DIP_SLOPE * samples.get(index - 1).ground().distanceTo(samples.get(index).ground());
    }

    /** The first knot past a display distance, or the last knot. */
    public int after(double distance) {
        int index = 0;
        while (index < knots.size() - 1 && knots.get(index).distance() <= distance + EPSILON) index++;
        return index;
    }

    public Knot at(double distance) {
        int index = after(distance);
        var to = knots.get(index);
        if (index == 0 || distance >= to.distance()) return to;
        var from = knots.get(index - 1);
        double fraction = Math.max(0, (distance - from.distance()) / (to.distance() - from.distance()));
        return new Knot(from.ground().lerp(to.ground(), fraction), from.point().lerp(to.point(), fraction), distance,
            from.along() + (to.along() - from.along()) * fraction);
    }

    /** The display distance of the closest point on the line, or NaN if none is within reach. */
    public double project(Vec3 point, double reach) {
        double nearest = reach * reach, distance = Double.NaN;
        for (int i = 0; i < knots.size(); i++) {
            var from = knots.get(i);
            var to = knots.get(Math.min(i + 1, knots.size() - 1));
            double fraction = fraction(from.point(), to.point(), point);
            double separation = point.distanceToSqr(from.point().lerp(to.point(), fraction));
            if (separation >= nearest) continue;
            nearest = separation;
            distance = from.distance() + (to.distance() - from.distance()) * fraction;
        }
        return distance;
    }

    /** Where the closest point of a straight span lies between its ends, from 0 to 1. */
    public static double fraction(Vec3 from, Vec3 to, Vec3 point) {
        var span = to.subtract(from);
        return span.lengthSqr() == 0 ? 0 : Math.clamp(point.subtract(from).dot(span) / span.lengthSqr(), 0, 1);
    }

    private static List<Sample> corners(DisplayRoute display, WorldCollisionAdapter world) {
        var route = display.route();
        var points = route.waypoints();
        var corners = new ArrayList<Sample>();
        double distance = display.startDistance();
        if (!points.isEmpty()) corners.add(new Sample(points.getFirst(), distance, true));
        for (int start = 0; start < route.segments().size(); ) {
            boolean jump = route.segments().get(start) == TraversalType.JUMP;
            int end = start + 1;
            while (jump && end < route.segments().size() && route.segments().get(end) == TraversalType.JUMP
                && !supported(points.get(end), world)) end++;
            var from = points.get(start);
            var to = points.get(end);
            double finish = distance;
            for (int i = start; i < end; i++) finish += route.segmentVector(i).length();

            double rise = to.y - from.y, run = to.subtract(from).horizontalDistance();
            // Walks only take single steps, so even a steep one is a flight of stairs.
            if (jump && Math.abs(rise) > STEP_HEIGHT && run > EPSILON) {
                // Cross at the upper level, so the line goes over the edge instead of through it.
                double over = rise < 0 ? edge(from, to, world) : 0;
                var above = from.lerp(to, over);
                double scale = (finish - distance) / (run + Math.abs(rise));
                corners.add(new Sample(new Vec3(above.x, Math.max(from.y, to.y), above.z), distance + scale * (rise < 0 ? run * over : rise), true));
                if (rise < 0 && over < 1)
                    corners.add(new Sample(new Vec3(above.x, to.y, above.z), distance + scale * (run * over - rise), true));
            }
            corners.add(new Sample(to, finish, true));
            distance = finish;
            start = end;
        }
        return corners;
    }

    /** How far a drop has to cross before nothing is left between the line and the landing's level, from 0 to 1. */
    private static double edge(Vec3 from, Vec3 to, WorldCollisionAdapter world) {
        int steps = (int) Math.ceil(to.subtract(from).horizontalDistance() / EDGE_SPACING);
        int step = steps;
        while (step > 0) {
            var next = from.lerp(to, (step - 1) / (double) steps);
            var column = new AABB(next.x, to.y + CEILING_GAP, next.z, next.x, from.y + HEIGHT, next.z).inflate(CLEARANCE, 0, CLEARANCE);
            if (!world.loaded(column) || !world.collisions(column).isEmpty()) break;
            step--;
        }
        return step / (double) steps;
    }

    private static boolean supported(Vec3 feet, WorldCollisionAdapter world) {
        var sole = new AABB(feet.x, feet.y - CEILING_GAP, feet.z, feet.x, feet.y, feet.z).inflate(CLEARANCE, 0, CLEARANCE);
        return world.loaded(sole) && !world.collisions(sole).isEmpty();
    }

    private static List<Sample> samples(List<Sample> corners) {
        var samples = new ArrayList<Sample>();
        for (int i = 0; i < corners.size(); i++) {
            if (i > 0) {
                var from = corners.get(i - 1);
                var to = corners.get(i);
                int steps = (int) Math.ceil(to.ground().subtract(from.ground()).horizontalDistance() / SPACING);
                for (int step = 1; step < steps; step++) {
                    double fraction = step / (double) steps;
                    samples.add(new Sample(from.ground().lerp(to.ground(), fraction),
                        from.distance() + (to.distance() - from.distance()) * fraction, false));
                }
            }
            samples.add(corners.get(i));
        }
        return samples;
    }

    public static double clearHeight(Vec3 from, Vec3 to, WorldCollisionAdapter world) {
        double upper = Math.max(from.y, to.y);
        var space = new AABB(from, to).inflate(CLEARANCE, 0, CLEARANCE);
        space = new AABB(space.minX, upper + STEP_HEIGHT, space.minZ, space.maxX, upper + HEIGHT + CLEARANCE + CEILING_GAP, space.maxZ);
        if (!world.loaded(space)) return HEIGHT;
        double height = HEIGHT;
        // A shape that starts lower is a step beside the route, not a ceiling.
        for (var box : world.collisions(space))
            if (box.minY >= upper + STEP_HEIGHT) height = Math.min(height, box.minY - CLEARANCE - CEILING_GAP - upper);
        if (height < NavigationMovementProfile.BODY_HEIGHT + CLEARANCE) height = Math.min(height, CHEST_HEIGHT);
        return Math.max(LOWEST, height);
    }
}

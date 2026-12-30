package net.methanium.veiled.client.navigation;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.display.GuidanceLine;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.minecraft.world.phys.Vec3;

/** The invisible start of the guidance line. It trails the player and aims at the next corner they can reach. */
final class GuidanceAnchor {
    static final double LEASH = 2;
    static final double HIDDEN_RADIUS = 3;
    // The fade ends at this multiple of the hidden radius.
    static final double FADE = 4 / 3.;

    private static final double SMALLEST_RADIUS = .75;
    private static final double HEIGHT_SLACK = .6;
    private static final double CLIMBABLE = NavigationMovementProfile.JUMP_RISE;
    private static final double TELEPORT = 4;
    private static final double CORNER_REACH = .75;
    private static final double LOOK_AHEAD = 24;
    private static final double LOOK_INTERVAL = .2;
    private static final double TURNED_AWAY = 2;
    private static final double LOST_SECONDS = .5;
    private static final double SAME_CORNER = .8;
    private static final double PREVIEW = 14;
    private static final double PREVIEW_STEP = .5;
    private static final double STARTED_DOWN = .3;
    private static final double CORNER_CUT = .5;
    private static final int LANDING_KNOTS = 8;

    interface Surroundings {
        /** Whether the line can run straight between two points. Doors count as open. */
        boolean open(Vec3 from, Vec3 to);
        default Vec3 raised(Vec3 ground) { return ground.add(0, GuidanceLine.HEIGHT, 0); }
        /** Whether the player would see one point from another. */
        boolean visible(Vec3 from, Vec3 to);
        /** Whether the player can walk straight between two points on the ground. */
        boolean walkable(Vec3 from, Vec3 to);
    }

    /** The route to follow, how far along it the player is, and where it is cut off. */
    record Guide(GuidanceLine line, double progress, double limit, boolean corridorOnly) {}
    record Pose(Vec3 feet, Vec3 eyes, boolean grounded) {}

    private GuidanceLine line;
    private Vec3 anchor, raisedAnchor, feet;
    private double ground;
    private double target, aim;
    private double hidden = HIDDEN_RADIUS, wantedHidden = HIDDEN_RADIUS;
    private double sinceLook;
    private boolean stranded;
    // Set after returning to an earlier corner, so old route progress does not skip it again.
    private boolean returned;
    private double closest = Double.POSITIVE_INFINITY, lostFor;

    /** Where the moving leg starts, or null while it would lead back up a ledge. */
    Vec3 start() { return stranded ? null : raisedAnchor; }
    /** Display distance at which the moving leg joins the fixed line. */
    double aim() { return aim; }
    /** Nothing may render this close to the player. */
    double hidden() { return hidden; }

    void snap() { feet = null; }

    void update(double seconds, Guide guide, Pose pose, Surroundings world) {
        boolean snapped = feet == null || feet.distanceTo(pose.feet()) > TELEPORT;
        if (snapped) {
            anchor = pose.feet();
            ground = anchor.y;
            line = null;
            hidden = wantedHidden = HIDDEN_RADIUS;
            sinceLook = 0;
        }
        var previous = feet == null || snapped ? pose.feet() : feet;
        feet = pose.feet();
        if (guide.line() != line) follow(guide);
        if (pose.grounded()) ground = feet.y;

        boolean landed = pose.grounded() && anchor.y - ground > CLIMBABLE;
        if (landed) anchor = feet;
        else {
            drag(previous);
            double level = Math.clamp(anchor.y, ground - HEIGHT_SLACK, ground + HEIGHT_SLACK);
            anchor = new Vec3(anchor.x, ease(anchor.y, level, 12, seconds), anchor.z);
        }

        raisedAnchor = world.raised(anchor);
        sinceLook += seconds;
        if (snapped || landed || sinceLook >= LOOK_INTERVAL) {
            look(guide, pose, world);
            sinceLook = 0;
        }
        aim = Math.abs(target - aim) < .02 ? target : ease(aim, target, 6, seconds);
        hidden = Math.abs(wantedHidden - hidden) < .01 ? wantedHidden : ease(hidden, wantedHidden, 5, seconds);

        var join = line.at(Math.min(aim, guide.limit()));
        if (!stranded && (!world.open(raisedAnchor, join.point()) || guide.corridorOnly() && cutsCorner(join.ground()))) {
            var body = new Vec3(feet.x, ground, feet.z);
            anchor = anchor.distanceTo(body) < .02 ? body : anchor.lerp(body, 1 - Math.exp(-5 * seconds));
            raisedAnchor = world.raised(anchor);
        }
    }

    // An authored corridor may be narrower than the shortcut a trailing anchor takes past the last corner.
    private boolean cutsCorner(Vec3 join) {
        int passed = line.after(aim - 1e-3) - 1;
        if (passed <= 0) return false;
        var corner = line.knots().get(passed).ground();
        double along = GuidanceLine.fraction(anchor.horizontal(), join.horizontal(), corner.horizontal());
        return along > 0 && along < 1 && offset(corner, anchor, join) > offset(corner, feet, join) + CORNER_CUT;
    }

    /** Horizontal distance of a point from the straight line through two others. */
    private static double offset(Vec3 point, Vec3 from, Vec3 to) {
        var line = to.subtract(from).horizontal();
        double length = line.length();
        return length < 1e-6 ? 0 : point.subtract(from).horizontal().cross(line).length() / length;
    }

    private static double ease(double from, double to, double rate, double seconds) {
        return to + (from - to) * Math.exp(-rate * seconds);
    }

    // Short pulls keep the anchor's path the same at any frame rate.
    private void drag(Vec3 previous) {
        int steps = Math.max(1, (int) Math.ceil(previous.subtract(feet).horizontalDistance() / .1));
        for (int step = 1; step <= steps; step++) {
            var body = previous.lerp(feet, step / (double) steps);
            double x = anchor.x - body.x, z = anchor.z - body.z;
            double distance = Math.hypot(x, z);
            if (distance > LEASH) anchor = new Vec3(body.x + x * LEASH / distance, anchor.y, body.z + z * LEASH / distance);
        }
    }

    private void follow(Guide guide) {
        var next = guide.line();
        double corner = line == null ? Double.NaN : matching(next, line.at(target).ground());
        double joined = Double.isNaN(corner) ? Double.NaN : next.project(line.at(aim).point(), SAME_CORNER);
        line = next;
        if (Double.isNaN(corner)) {
            aimFor(line.after(guide.progress()));
            aim = target;
        } else {
            target = corner;
            aim = Double.isNaN(joined) ? target : joined;
        }
        stranded = false;
    }

    private static double matching(GuidanceLine line, Vec3 corner) {
        double nearest = SAME_CORNER, distance = Double.NaN;
        for (var knot : line.knots()) {
            double separation = knot.ground().distanceTo(corner);
            if (separation >= nearest) continue;
            nearest = separation;
            distance = knot.distance();
        }
        return distance;
    }

    private void aimFor(int knot) {
        target = line.knots().get(knot).distance();
        closest = Double.POSITIVE_INFINITY;
        lostFor = 0;
        returned = false;
    }

    private int targetKnot() { return line.after(target - 1e-3); }

    private void look(Guide guide, Pose pose, Surroundings world) {
        var knots = line.knots();
        var body = new Vec3(feet.x, ground, feet.z);
        if (pose.grounded()) land(body, world);

        int next = targetKnot();
        int reached = next;
        while (reached < knots.size() - 1 && !staysAbove(knots.get(reached).ground(), knots.get(reached + 1).ground(), body)
            && (!returned && guide.progress() >= knots.get(reached).distance() - 1e-3 || at(knots.get(reached).ground(), body))) reached++;
        if (reached == next && next < knots.size() - 1 && !guide.corridorOnly() && pose.grounded()
                && !staysAbove(knots.get(next).ground(), knots.get(next + 1).ground(), body)
                && level(body, knots.get(next).ground(), knots.get(next + 1).ground())
                && reachable(knots.get(next + 1), body, world) && world.open(raisedAnchor, knots.get(next + 1).point())) reached++;
        if (reached != next) aimFor(reached);
        else if (!guide.corridorOnly()) turnBack(next, body, world);

        preview(guide, pose, world);
    }

    // At the top of a drop or ladder, the line must keep running to the edge until the player goes down.
    private static boolean staysAbove(Vec3 corner, Vec3 next, Vec3 body) {
        return next.y < corner.y && next.subtract(corner).horizontalDistance() < .01 && body.y > corner.y - STARTED_DOWN;
    }

    // Skipping the foot or top of a flight would draw the line through the air instead of along the steps.
    private static boolean level(Vec3 body, Vec3 corner, Vec3 next) {
        return Math.abs(body.lerp(next, GuidanceLine.fraction(body, next, corner)).y - corner.y) < HEIGHT_SLACK;
    }

    private static boolean at(Vec3 corner, Vec3 body) {
        return corner.subtract(body).horizontalDistance() < CORNER_REACH && Math.abs(corner.y - body.y) < CLIMBABLE;
    }

    private static boolean reachable(GuidanceLine.Knot knot, Vec3 body, Surroundings world) {
        return knot.ground().distanceTo(body) < LOOK_AHEAD && world.open(world.raised(body), knot.point())
            && world.walkable(body, knot.ground());
    }

    // Below the current leg by more than a jump, only corners at the player's level are reachable.
    private void land(Vec3 body, Surroundings world) {
        var knots = line.knots();
        int next = targetKnot();
        var from = knots.get(Math.max(0, next - 1)).ground();
        var to = knots.get(next).ground();
        stranded = from.lerp(to, GuidanceLine.fraction(from, to, body)).y - body.y > CLIMBABLE;
        if (!stranded) return;
        for (int i = next; i < Math.min(knots.size(), next + LANDING_KNOTS); i++) {
            if (Math.abs(knots.get(i).ground().y - body.y) > CLIMBABLE || !reachable(knots.get(i), body, world)) continue;
            aimFor(i);
            aim = target;
            stranded = false;
            return;
        }
    }

    private void turnBack(int next, Vec3 body, Surroundings world) {
        var corner = line.knots().get(next);
        double distance = corner.ground().distanceTo(body);
        closest = Math.min(closest, distance);
        lostFor = world.open(world.raised(body), corner.point()) ? 0 : lostFor + sinceLook;
        if (next == 0 || lostFor < LOST_SECONDS || distance < closest + TURNED_AWAY
                || !reachable(line.knots().get(next - 1), body, world)) return;
        aimFor(next - 1);
        returned = true;
    }

    private void preview(Guide guide, Pose pose, Surroundings world) {
        double farthest = 0;
        boolean occluded = false;
        for (var point : upcoming(guide)) {
            double distance = bodyDistance(point, feet);
            if (distance <= farthest || distance < SMALLEST_RADIUS) continue;
            if (!world.visible(pose.eyes(), point)) {
                occluded = true;
                continue;
            }
            farthest = distance;
            if (farthest >= HIDDEN_RADIUS * FADE) break;
        }
        if (!occluded || farthest >= HIDDEN_RADIUS * FADE) wantedHidden = HIDDEN_RADIUS;
        // With nothing in sight at any distance, a smaller radius would not help.
        else if (farthest > 0) wantedHidden = Math.clamp((farthest - .5) / FADE, SMALLEST_RADIUS, HIDDEN_RADIUS);
    }

    private List<Vec3> upcoming(Guide guide) {
        double limit = Math.min(guide.limit(), line.knots().getLast().distance());
        double join = Math.min(aim, limit);
        var end = line.at(join).point();
        var corners = new ArrayList<Vec3>();
        if (!stranded)
            corners.add(raisedAnchor.lerp(end, GuidanceLine.fraction(raisedAnchor, end, feet.add(0, GuidanceLine.HEIGHT, 0))));
        corners.add(end);
        for (int i = line.after(join); i < line.knots().size() && join < limit; i++) {
            var knot = line.knots().get(i);
            if (knot.distance() > limit) {
                corners.add(line.at(limit).point());
                break;
            }
            corners.add(knot.point());
        }

        var points = new ArrayList<Vec3>();
        double travelled = 0;
        for (int i = 1; i < corners.size() && travelled < PREVIEW; i++) {
            double length = corners.get(i - 1).distanceTo(corners.get(i));
            for (double at = 0; at < length && travelled + at < PREVIEW; at += PREVIEW_STEP)
                points.add(corners.get(i - 1).lerp(corners.get(i), at / length));
            if (travelled + length >= PREVIEW) return points;
            travelled += length;
        }
        points.add(corners.getLast());
        return points;
    }

    /** Distance from a standing player's body, from the feet to the top of the head. */
    private static double bodyDistance(Vec3 point, Vec3 feet) {
        var offset = point.subtract(feet);
        return new Vec3(offset.x, offset.y - Math.clamp(offset.y, 0, NavigationMovementProfile.BODY_HEIGHT), offset.z).length();
    }
}

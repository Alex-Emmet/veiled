package net.methanium.veiled.client.navigation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import net.methanium.veiled.client.navigation.NavigationSurfaceRenderer.Leg;
import net.methanium.veiled.client.presentation.GuidanceAppearance;
import net.methanium.veiled.infrastructure.navigation.display.GuidanceLine;
import net.minecraft.world.phys.Vec3;

/** Moves the guidance line from where it was drawn to its new place when the route changes. */
final class GuidanceTransition {
    static final double FADE_MARGIN = 4;
    private static final double SECONDS = .8;
    private static final double SPACING = .75;
    private static final double COINCIDENT = 1e-6;
    // Smaller differences than this are not worth drawing.
    private static final double SAME = .01;

    private record Point(Vec3 position, double along) {}
    /** How far the line was from its new {@code place}, a point {@code along} the new line. */
    private record Shift(double along, Vec3 place, Vec3 offset) {}

    private GuidanceLine line;
    private List<Leg> target = List.of(), shown = List.of();
    private List<Shift> shifts = List.of();
    private double farthest, elapsed, remaining;
    private boolean replaced;

    void reset() {
        line = null;
        target = List.of();
        shown = List.of();
        shifts = List.of();
    }

    /** Returns the legs to draw, given the legs of the current line. */
    List<Leg> update(double seconds, GuidanceLine next, List<Leg> legs, double visibility) {
        replaced = line != null && line != next;
        target = legs;
        if (replaced) {
            var before = sample(shown, visibility);
            var after = sample(legs, visibility);
            shifts = match(withSharedPoints(before, after), withSharedPoints(after, before));
            farthest = shifts.stream().mapToDouble(shift -> shift.offset().length()).max().orElse(0);
            elapsed = 0;
        } else elapsed += seconds;
        line = next;
        remaining = 1 - GuidanceAppearance.smoothstep(0, SECONDS, elapsed);
        if (farthest * remaining < SAME) shifts = List.of();
        shown = shifts.isEmpty() ? legs : shifted(legs);
        return shown;
    }

    /** Whether the last update switched to another line. */
    boolean replaced() { return replaced; }

    /** How much of the way to the current line is left, from 1 to 0. */
    double remaining() { return shifts.isEmpty() ? 0 : remaining; }

    /** The place on the current line that a point on the drawn line moves to. */
    double along(Vec3 drawn) {
        var points = new ArrayList<Point>();
        for (var shift : shifts) points.add(new Point(shift.place().add(shift.offset().scale(remaining)), shift.along()));
        if (points.isEmpty()) {
            for (var leg : target) {
                points.add(new Point(leg.from(), leg.along()));
                points.add(new Point(leg.to(), leg.along() + leg.delta().length()));
            }
        }

        double nearest = Double.POSITIVE_INFINITY, along = 0;
        for (int i = 0; i < points.size(); i++) {
            var from = points.get(i);
            var to = points.get(Math.min(i + 1, points.size() - 1));
            double fraction = GuidanceLine.fraction(from.position(), to.position(), drawn);
            double distance = drawn.distanceToSqr(from.position().lerp(to.position(), fraction));
            if (distance >= nearest) continue;
            nearest = distance;
            along = from.along() + (to.along() - from.along()) * fraction;
        }
        return along;
    }

    /** A point on the current line, which must have at least one leg. */
    Vec3 at(double along) {
        int index = 0;
        while (index < target.size() - 1 && target.get(index + 1).along() <= along) index++;
        var leg = target.get(index);
        return leg.from().lerp(leg.to(), Math.clamp((along - leg.along()) / leg.delta().length(), 0, 1));
    }

    private static List<Point> sample(List<Leg> legs, double visibility) {
        var points = new ArrayList<Point>();
        for (var leg : legs) {
            double length = leg.delta().length();
            double start = Math.max(0, leg.visibleFrom()), end = Math.min(length, visibility - leg.travelled());
            if (end <= start) continue;
            int steps = (int) Math.ceil((end - start) / SPACING);
            for (int step = points.isEmpty() ? 0 : 1; step <= steps; step++) {
                double at = start + (end - start) * step / steps;
                points.add(new Point(leg.from().lerp(leg.to(), at / length), leg.along() + at));
            }
        }
        return points;
    }

    /** Give overlapping spans the same samples even when their ends or sampling intervals differ. */
    private static List<Point> withSharedPoints(List<Point> line, List<Point> other) {
        var points = new ArrayList<>(line);
        for (int i = 1; i < line.size(); i++) {
            var from = line.get(i - 1);
            var to = line.get(i);
            var direction = to.position().subtract(from.position()).normalize();
            for (int j = 1; j < other.size(); j++) {
                var previous = other.get(j - 1).position();
                var next = other.get(j).position();
                var span = next.subtract(previous);
                if (span.dot(direction) <= 0
                        || previous.subtract(from.position()).cross(direction).lengthSqr() > COINCIDENT * COINCIDENT
                        || next.subtract(from.position()).cross(direction).lengthSqr() > COINCIDENT * COINCIDENT) continue;
                addInterior(points, from, to, previous);
                addInterior(points, from, to, next);
            }
        }
        points.sort(Comparator.comparingDouble(Point::along));
        var unique = new ArrayList<Point>();
        for (var point : points)
            if (unique.isEmpty() || point.along() - unique.getLast().along() > COINCIDENT) unique.add(point);
        return unique;
    }

    private static void addInterior(List<Point> points, Point from, Point to, Vec3 point) {
        double fraction = GuidanceLine.fraction(from.position(), to.position(), point);
        if (fraction > COINCIDENT && fraction < 1 - COINCIDENT)
            points.add(new Point(point, from.along() + (to.along() - from.along()) * fraction));
    }

    /** Pairs both lines in order, favoring shared points before minimizing movement. */
    private static List<Shift> match(List<Point> before, List<Point> after) {
        if (before.isEmpty() || after.isEmpty()) return List.of();
        // A shared point outweighs the cost of pairing all other points.
        double reach = 0;
        var origin = before.getFirst().position();
        for (var point : before) reach = Math.max(reach, point.position().distanceToSqr(origin));
        for (var point : after) reach = Math.max(reach, point.position().distanceToSqr(origin));
        double shared = 1 + 4 * reach * (before.size() + after.size());
        var costs = new double[before.size()][after.size()];
        for (int i = 0; i < before.size(); i++) {
            for (int j = 0; j < after.size(); j++) {
                double least = i == 0 && j == 0 ? 0 : Double.POSITIVE_INFINITY;
                if (i > 0) least = costs[i - 1][j];
                if (j > 0) least = Math.min(least, costs[i][j - 1]);
                if (i > 0 && j > 0) least = Math.min(least, costs[i - 1][j - 1]);
                double distance = before.get(i).position().distanceToSqr(after.get(j).position());
                costs[i][j] = least + (distance < COINCIDENT * COINCIDENT ? -shared : distance);
            }
        }

        var shifts = new ArrayList<Shift>();
        int i = before.size() - 1, j = after.size() - 1;
        while (true) {
            shifts.add(new Shift(after.get(j).along(), after.get(j).position(), before.get(i).position().subtract(after.get(j).position())));
            if (i == 0 && j == 0) break;
            double both = i > 0 && j > 0 ? costs[i - 1][j - 1] : Double.POSITIVE_INFINITY;
            double old = i > 0 ? costs[i - 1][j] : Double.POSITIVE_INFINITY;
            double next = j > 0 ? costs[i][j - 1] : Double.POSITIVE_INFINITY;
            if (both <= old && both <= next) {
                i--;
                j--;
            } else if (old <= next) i--;
            else j--;
        }
        Collections.reverse(shifts);
        return shifts;
    }

    private List<Leg> shifted(List<Leg> legs) {
        if (legs.isEmpty()) return legs;
        var points = new ArrayList<Vec3>();
        var first = legs.getFirst();
        double visibleFrom = Math.max(0, first.visibleFrom());
        double start = first.along() + visibleFrom;
        Vec3 head = first.from().lerp(first.to(), visibleFrom / first.delta().length());
        Shift previous = null;
        int index = 0;
        for (var shift : shifts) {
            if (shift.along() < start) {
                previous = shift;
                continue;
            }
            if (points.isEmpty() && shift.along() > start) {
                points.add(head.add(offsetAt(start, previous, shift).scale(remaining)));
            }
            while (index < legs.size() - 1 && legs.get(index + 1).along() <= shift.along()) {
                var join = legs.get(++index);
                if (join.along() > start && join.along() < shift.along())
                    points.add(join.from().add(offsetAt(join.along(), previous, shift).scale(remaining)));
            }
            var leg = legs.get(index);
            if (shift.along() > leg.along() + leg.delta().length() + COINCIDENT) break;
            double fraction = Math.min(1, (shift.along() - leg.along()) / leg.delta().length());
            points.add(leg.from().lerp(leg.to(), fraction).add(shift.offset().scale(remaining)));
            previous = shift;
        }
        if (points.size() < 2) return legs;

        var result = new ArrayList<Leg>();
        var from = points.getFirst();
        double travelled = first.travelled() + visibleFrom;
        double along = start;
        for (int i = 1; i < points.size(); i++) {
            var to = points.get(i);
            if (i < points.size() - 1) {
                var next = points.get(i + 1);
                if (to.distanceToSqr(from.lerp(next, GuidanceLine.fraction(from, next, to))) < COINCIDENT * COINCIDENT) continue;
            }
            double length = from.distanceTo(to);
            if (length < COINCIDENT) continue;
            result.add(new Leg(from, to, along, travelled, Double.NEGATIVE_INFINITY));
            along += length;
            travelled += length;
            from = to;
        }
        return result;
    }

    private static Vec3 offsetAt(double along, Shift previous, Shift next) {
        return previous == null ? next.offset() :
            previous.offset().lerp(next.offset(), (along - previous.along()) / (next.along() - previous.along()));
    }
}

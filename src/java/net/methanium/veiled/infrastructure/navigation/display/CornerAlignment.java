package net.methanium.veiled.infrastructure.navigation.display;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.phys.Vec3;

/**
 * Pairs a new path's corners with the shown ones ahead of the player. Corners between two pairs may differ
 * while they stay beside the line and the new path is not a real shortcut.
 */
final class CornerAlignment {
    static final double LINE_DISTANCE = 2.01;
    static final double LINE_HEIGHT = 1.25;
    private static final double SAME_CORNER_DISTANCE = .75;
    // Corners sit on half-block waypoints, so equally good paths differ by about this much.
    private static final double LENGTH_NOISE = .5;
    private static final int MAX_STEP = 6;

    /** How far a new corner may lie from the shown one. A slope change must meet the same rise and fall. */
    enum Corner { FREE, SLOPE, REQUIRED }

    /** Indices of a shown corner and of the new corner it stands for. The first pair is the start of the line. */
    record Pair(int shown, int next) {}
    private record Chain(int reached, double cost, Pair pair, Chain rest) {}

    private final NavigationRoute shown, next;
    private final List<Corner> corners;
    private final Map<Pair, Chain> chains = new HashMap<>();

    CornerAlignment(NavigationRoute shown, NavigationRoute next, List<Corner> corners) {
        this.shown = shown;
        this.next = next;
        this.corners = corners;
    }

    /** The pairs that follow the new path the furthest from a join on the shown leg. */
    List<Pair> pairs(int leg, Vec3 join) {
        var start = new Pair(leg, 0);
        var pending = new ArrayDeque<Search>();
        pending.push(new Search(start));
        while (!pending.isEmpty()) {
            var search = pending.peek();
            var pair = search.best.pair();
            if (search.shown > Math.min(pair.shown() + MAX_STEP, shown.segments().size())
                    || search.best.reached() == next.segments().size() && search.best.cost() == 0) {
                chains.put(pair, search.best);
                pending.pop();
                continue;
            }
            if (search.next > Math.min(pair.next() + MAX_STEP, next.segments().size())) {
                search.shown++;
                search.next = pair.next() + 1;
                continue;
            }
            var end = new Pair(search.shown, search.next);
            if (!matches(end) || !equivalent(pair, end, join)) {
                search.next++;
                continue;
            }
            var rest = chains.get(end);
            if (rest == null) {
                pending.push(new Search(end));
                continue;
            }
            double cost = rest.cost() + offset(end, join) + (end.shown() - pair.shown() - 1) + (end.next() - pair.next() - 1);
            if (rest.reached() > search.best.reached() || rest.reached() == search.best.reached() && cost < search.best.cost())
                search.best = new Chain(rest.reached(), cost, pair, rest);
            search.next++;
        }
        var pairs = new ArrayList<Pair>();
        for (var chain = chains.remove(start); chain != null; chain = chain.rest()) pairs.add(chain.pair());
        return pairs;
    }

    private static final class Search {
        private Chain best;
        private int shown, next;

        Search(Pair pair) {
            best = new Chain(pair.next(), 0, pair, null);
            shown = pair.shown() + 1;
            next = pair.next() + 1;
        }
    }

    private boolean matches(Pair pair) {
        var from = shown.waypoints().get(pair.shown());
        var to = next.waypoints().get(pair.next());
        return switch (corners.get(pair.next())) {
            case FREE -> from.distanceTo(to) <= SAME_CORNER_DISTANCE;
            case REQUIRED -> from.equals(to);
            case SLOPE -> Math.abs(from.y - to.y) <= LegWalk.LEVEL && from.subtract(to).horizontalDistance() <= LINE_DISTANCE
                && pair.shown() < shown.segments().size()
                && direction(shown, pair.shown() - 1) == direction(next, pair.next() - 1)
                && direction(shown, pair.shown()) == direction(next, pair.next());
        };
    }

    private static int direction(NavigationRoute route, int segment) {
        double rise = route.segmentVector(segment).y;
        return Math.abs(rise) <= LegWalk.LEVEL ? 0 : rise > 0 ? 1 : -1;
    }

    private boolean equivalent(Pair from, Pair to, Vec3 join) {
        var traversal = next.segments().get(from.next());
        if (shown.segments().subList(from.shown(), to.shown()).stream().anyMatch(type -> type != traversal)) return false;
        if (single(from, to)) return true;
        if (traversal == TraversalType.JUMP
                || traversal == TraversalType.CLIMB && (from.next() != 0 || to.shown() != from.shown() + 1)
                || next.segments().subList(from.next(), to.next()).stream().anyMatch(type -> type != traversal)
                || corners.subList(from.next() + 1, to.next()).stream().anyMatch(corner -> corner != Corner.FREE)) return false;

        for (int i = from.shown() + 1; i < to.shown(); i++) {
            if (traversal == TraversalType.WALK && direction(shown, i - 1) != direction(shown, i)) return false;
        }
        var kept = new ArrayList<>(shown.waypoints().subList(from.shown(), to.shown() + 1));
        if (from.next() == 0) kept.set(0, join);
        var replaced = next.waypoints().subList(from.next(), to.next() + 1);
        return beside(kept, replaced) && beside(replaced, kept)
            && length(kept) <= length(replaced) + offset(from, join) + offset(to, join) + LENGTH_NOISE;
    }

    /** Whether both routes have one leg between these pairs. */
    static boolean single(Pair from, Pair to) {
        return to.shown() == from.shown() + 1 && to.next() == from.next() + 1;
    }

    private double offset(Pair pair, Vec3 join) {
        return (pair.next() == 0 ? join : shown.waypoints().get(pair.shown())).distanceTo(next.waypoints().get(pair.next()));
    }

    private static boolean beside(List<Vec3> points, List<Vec3> line) {
        return points.stream().allMatch(point -> {
            for (int i = 1; i < line.size(); i++) if (beside(point, project(point, line.get(i - 1), line.get(i)))) return true;
            return false;
        });
    }

    static boolean beside(Vec3 point, Vec3 projection) {
        return point.subtract(projection).horizontalDistance() <= LINE_DISTANCE && Math.abs(point.y - projection.y) <= LINE_HEIGHT;
    }

    static Vec3 project(Vec3 point, Vec3 from, Vec3 to) {
        var span = to.subtract(from);
        double length = span.lengthSqr();
        return length == 0 ? from : from.add(span.scale(Math.clamp(point.subtract(from).dot(span) / length, 0, 1)));
    }

    private static double length(List<Vec3> points) {
        double length = 0;
        for (int i = 1; i < points.size(); i++) length += points.get(i - 1).distanceTo(points.get(i));
        return length;
    }
}

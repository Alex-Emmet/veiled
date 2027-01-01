package net.methanium.veiled.infrastructure.navigation.direction;

import static net.methanium.veiled.spatial.navigation.NavigationMovementProfile.BODY_HEIGHT;
import static net.methanium.veiled.spatial.navigation.NavigationMovementProfile.BODY_WIDTH;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.direction.WalkField.Connection;
import net.methanium.veiled.infrastructure.navigation.direction.WalkField.Spot;
import net.methanium.veiled.infrastructure.navigation.display.DisplayTerrain;
import net.methanium.veiled.infrastructure.navigation.display.NavigationRouteProgress;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The stretch of a route a player sees. It is looked up from stored directions, and grows as the player walks.
 * A map keeps its blocks while it is played, so the published directions need no checks.
 */
public final class GuidedRoute {
    public enum Status { NO_START, UNREACHABLE, FOLLOWING, LOADING }

    /** How much more than the visible length is traced, so the route grows in few, large pieces. */
    private static final double SPARE_LENGTH = 24;
    private static final double STRAY_DISTANCE = 1.5;
    private static final double SHOWN_STRAY_DISTANCE = 1;
    private static final double AT_SPOT = .4;
    private static final int LOOKUP_INTERVAL = 10;

    private final WalkField field;
    private final DirectionMap directions;
    private final double length;
    private RouteTrace trace;
    private NavigationRoute route = NavigationRoute.EMPTY;
    /** The waypoint at which each spot of the trace lies. */
    private int[] waypoints = {};
    private final NavigationRouteProgress progress = new NavigationRouteProgress();
    private Status status = Status.NO_START;
    private int updates, lookupAt;
    private long revision;

    /** @param length how much of the route is drawn */
    public GuidedRoute(WalkField field, DirectionMap directions, double length) {
        this.field = field;
        this.directions = directions;
        this.length = length;
    }

    public Status status() { return status; }
    public NavigationRoute route() { return route; }
    public NavigationRouteProgress progress() { return progress; }
    /** Changes with every new route. */
    public long revision() { return revision; }
    public Set<Vec3> kept() { return trace == null ? Set.of() : trace.kept(); }

    /** More data arrived. */
    public void dataArrived() { lookupAt = 0; }

    /**
     * @param airborne keeps the current route, because a player in the air has no spot yet
     * @param shown the straightened route the player sees, or null
     */
    public void update(Vec3 feet, boolean airborne, DisplayTerrain terrain, NavigationRoute shown) {
        updates++;
        if (trace != null) progress.update(route, feet, airborne);
        if (airborne) return;

        if (trace == null || strayed(feet, shown)) {
            if (updates < lookupAt) return;
            lookUp(feet, terrain);
        } else extend(feet, terrain);
        if (trace != null) status = trace.end() == RouteTrace.End.MISSING_REGION && remaining() < length ? Status.LOADING : Status.FOLLOWING;
    }

    private boolean strayed(Vec3 feet, NavigationRoute shown) {
        return progress.distanceSquared() > STRAY_DISTANCE * STRAY_DISTANCE
            && (shown == null || shown.distanceSquared(feet) > SHOWN_STRAY_DISTANCE * SHOWN_STRAY_DISTANCE);
    }

    private void lookUp(Vec3 feet, DisplayTerrain terrain) {
        lookupAt = updates + LOOKUP_INTERVAL;
        var spots = field.around(feet);
        Spot start = null;
        boolean unreachable = false, missing = false;
        for (var spot : spots) {
            boolean leads = directions.leads(spot);
            boolean loaded = directions.loaded(spot.region());
            if (!leads && (loaded ? unreachable : missing)) continue;
            if ((spot.ladder() && spot.position().distanceTo(feet) <= AT_SPOT) || terrain.walkable(feet, spot.position())
                    || spot.position().equals(feet)) {
                if (leads) {
                    start = spot;
                    break;
                }
                if (loaded) unreachable = true;
                else missing = true;
            }
        }
        if (start == null) {
            // Someone standing where no spot can be walked to, such as on a fence, keeps the line they had.
            if (missing) {
                if (trace == null) discard(Status.LOADING);
            } else if (unreachable || trace == null) discard(unreachable ? Status.UNREACHABLE : Status.NO_START);
            return;
        }
        accept(RouteTrace.follow(field, directions, start, length + SPARE_LENGTH), feet, terrain);
    }

    private void discard(Status reason) {
        if (trace != null) revision++;
        trace = null;
        route = NavigationRoute.EMPTY;
        waypoints = new int[] {};
        progress.reset();
        status = reason;
    }

    private void accept(RouteTrace next, Vec3 feet, DisplayTerrain terrain) {
        trace = next;
        var evaluator = new WalkabilityEvaluator(terrain.world(), BODY_WIDTH, BODY_HEIGHT);
        var points = new ArrayList<Vec3>();
        var segments = new ArrayList<TraversalType>();
        waypoints = new int[next.spots().size()];
        points.add(next.spots().getFirst().position());
        for (int index = 0; index < next.traversals().size(); index++) {
            var from = next.spots().get(index);
            var target = next.spots().get(index + 1);
            var traversal = next.traversals().get(index);
            var stored = RouteTrace.passage(from.position(), target.position(), traversal);
            // A jump, fall or climb can have more than one way through, so draw the one that is clear.
            var shown = passage(terrain, evaluator, from, new Connection(target, traversal)).orElse(stored);
            for (var point : shown) {
                if (point.equals(points.getLast())) continue;
                points.add(point);
                segments.add(traversal);
            }
            waypoints[index + 1] = points.size() - 1;
        }
        route = new NavigationRoute(points, segments);
        progress.reset();
        progress.update(route, feet);
        revision++;
    }

    private int currentSpot() {
        int spot = 0;
        while (spot + 1 < waypoints.length && waypoints[spot + 1] <= progress.segmentIndex()) spot++;
        return spot;
    }

    /** The length of the trace ahead of the player. */
    private double remaining() {
        double remaining = 0;
        for (int spot = currentSpot(); spot + 1 < trace.spots().size(); spot++)
            remaining += trace.spots().get(spot).position().distanceTo(trace.spots().get(spot + 1).position());
        return remaining;
    }

    private void extend(Vec3 feet, DisplayTerrain terrain) {
        if (trace.end() == RouteTrace.End.ARRIVED || trace.end() == RouteTrace.End.UNREACHABLE) return;
        double remaining = remaining();
        if (remaining >= length) return;
        int current = currentSpot();
        var last = trace.spots().getLast();
        if (trace.end() == RouteTrace.End.MISSING_REGION && !directions.loaded(last.region())) return;
        if (trace.end() == RouteTrace.End.MISSING_REGION && directions.leads(last) && directions.at(last) != DirectionSearch.GOAL
                && field.follow(last, directions.at(last)) == null) return;

        var tail = RouteTrace.follow(field, directions, last, length + SPARE_LENGTH - remaining);
        var spots = new ArrayList<>(trace.spots().subList(current, trace.spots().size()));
        var traversals = new ArrayList<>(trace.traversals().subList(current, trace.traversals().size()));
        spots.addAll(tail.spots().subList(1, tail.spots().size()));
        traversals.addAll(tail.traversals());
        accept(new RouteTrace(spots, traversals, tail.end()), feet, terrain);
    }

    /** The way through a published connection, or empty to draw its stored shape. */
    private static Optional<List<Vec3>> passage(DisplayTerrain terrain, WalkabilityEvaluator evaluator, Spot from, Connection connection) {
        Vec3 start = from.position(), end = connection.target().position();
        if (!terrain.world().loaded(new AABB(start, end).inflate(1, 0, 1).expandTowards(0, BODY_HEIGHT, 0)))
            return Optional.empty();
        return switch (connection.traversal()) {
            case WALK -> Optional.empty();
            case CLIMB -> evaluator.climb(start, end);
            case JUMP -> evaluator.jump(start, end);
        };
    }
}

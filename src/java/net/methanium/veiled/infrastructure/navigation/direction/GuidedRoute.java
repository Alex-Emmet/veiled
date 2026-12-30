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
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The stretch of a route a player sees. It is looked up from stored directions, grows as the player walks,
 * and is led around blocks that changed since the map was published.
 */
public final class GuidedRoute {
    public enum Status { NO_START, UNREACHABLE, FOLLOWING, LOADING, REROUTING, BLOCKED }

    /** How much more than the visible length is traced, so the route grows in few, large pieces. */
    private static final double SPARE_LENGTH = 24;
    private static final double STRAY_DISTANCE = 1.5;
    private static final double SHOWN_STRAY_DISTANCE = 1;
    private static final double AT_SPOT = .4;
    private static final int LOOKUP_INTERVAL = 10;
    private static final int RETRY_INTERVAL = 100;
    private static final int DETOUR_LEAD = 12;
    private static final int DETOUR_SPOTS_PER_UPDATE = 48;
    private static final int CHECKS_PER_UPDATE = 16;

    private final WalkField field;
    private final DirectionMap directions;
    private final double length;
    private RouteTrace trace;
    private NavigationRoute route = NavigationRoute.EMPTY;
    /** The waypoint at which each spot of the trace lies. */
    private int[] waypoints = {};
    private final NavigationRouteProgress progress = new NavigationRouteProgress();
    private Status status = Status.NO_START;
    private LocalDetour detour;
    private int blockedSpot = -1, checkedUntil, checkedFrom = -1;
    private boolean unchecked = true;
    private int updates, lookupAt, retryAt;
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
    /** The first segment that is blocked, or -1. */
    public int blockedSegment() { return blockedSpot < 0 ? -1 : waypoints[blockedSpot]; }
    public Set<Vec3> kept() { return trace == null ? Set.of() : trace.kept(); }

    /** The world changed near the route, so it has to be checked again. */
    public void recheck() {
        unchecked = true;
        retryAt = 0;
    }

    /** More data arrived. */
    public void dataArrived() {
        lookupAt = 0;
        retryAt = 0;
    }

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
        if (trace == null) return;

        if (blockedSpot >= 0 && currentSpot() > blockedSpot) {
            // The player got past the obstacle on their own.
            detour = null;
            unchecked = true;
        }
        if (detour != null) advanceDetour(feet, terrain);
        else if (unchecked || blockedSpot < 0 && currentSpot() > checkedFrom) check(terrain);
        else if (status == Status.BLOCKED && updates >= retryAt) {
            startDetour(terrain);
            status = Status.BLOCKED;
        }
    }

    private boolean strayed(Vec3 feet, NavigationRoute shown) {
        return progress.distanceSquared() > STRAY_DISTANCE * STRAY_DISTANCE
            && (shown == null || shown.distanceSquared(feet) > SHOWN_STRAY_DISTANCE * SHOWN_STRAY_DISTANCE);
    }

    private void lookUp(Vec3 feet, DisplayTerrain terrain) {
        lookupAt = updates + LOOKUP_INTERVAL;
        var spots = field.around(feet);
        Spot start = null;
        for (var spot : spots) {
            if (!directions.leads(spot)) continue;
            if ((spot.ladder() && spot.position().distanceTo(feet) <= AT_SPOT) || terrain.walkable(feet, spot.position())
                    || spot.position().equals(feet)) {
                start = spot;
                break;
            }
        }
        if (start == null) {
            boolean unreachable = spots.stream().anyMatch(spot -> directions.loaded(spot.region()));
            // Someone standing on a fence keeps the line they had.
            if (unreachable || trace == null) discard(unreachable ? Status.UNREACHABLE : Status.NO_START);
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
        detour = null;
        blockedSpot = -1;
        status = reason;
    }

    private void accept(RouteTrace next, Vec3 feet, DisplayTerrain terrain) {
        trace = next;
        detour = null;
        blockedSpot = -1;
        unchecked = true;
        checkedUntil = 0;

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
            var shown = traversal == TraversalType.WALK ? stored
                : passage(terrain, evaluator, from, new Connection(target, traversal)).orElse(stored);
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

    private void extend(Vec3 feet, DisplayTerrain terrain) {
        if (trace.end() == RouteTrace.End.ARRIVED || trace.end() == RouteTrace.End.UNREACHABLE || detour != null || blockedSpot >= 0) return;
        int current = currentSpot();
        double remaining = 0;
        for (int spot = current; spot + 1 < trace.spots().size() && remaining < length; spot++)
            remaining += trace.spots().get(spot).position().distanceTo(trace.spots().get(spot + 1).position());
        if (remaining >= length) return;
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

    private void check(DisplayTerrain terrain) {
        int current = currentSpot();
        if (unchecked) checkedUntil = current;
        checkedFrom = current;
        unchecked = false;
        blockedSpot = -1;
        status = Status.FOLLOWING;
        WalkabilityEvaluator evaluator = null;
        double travelled = 0;
        int checks = 0;
        for (int spot = current; spot < trace.traversals().size() && travelled < length; spot++) {
            var from = trace.spots().get(spot);
            var connection = new Connection(trace.spots().get(spot + 1), trace.traversals().get(spot));
            travelled += from.position().distanceTo(connection.target().position());
            if (spot < checkedUntil) continue;
            if (checks++ == CHECKS_PER_UPDATE) {
                // The next update goes on from here.
                checkedFrom = -1;
                return;
            }
            if (evaluator == null) evaluator = new WalkabilityEvaluator(terrain.world(), BODY_WIDTH, BODY_HEIGHT);
            if (!clear(terrain, evaluator, from, connection)) {
                blockedSpot = spot;
                startDetour(terrain);
                return;
            }
            checkedUntil = spot + 1;
        }
        if (travelled < length && trace.end() == RouteTrace.End.MISSING_REGION) status = Status.LOADING;
    }

    private void startDetour(DisplayTerrain terrain) {
        var evaluator = new WalkabilityEvaluator(terrain.world(), BODY_WIDTH, BODY_HEIGHT);
        detour = new LocalDetour(field, trace, Math.clamp(blockedSpot - DETOUR_LEAD, currentSpot(), blockedSpot), blockedSpot,
            (from, connection) -> clear(terrain, evaluator, from, connection));
        status = Status.REROUTING;
    }

    private void advanceDetour(Vec3 feet, DisplayTerrain terrain) {
        if (unchecked) {
            // The search may have relied on blocks that have changed since.
            detour = null;
            return;
        }
        detour.advance(DETOUR_SPOTS_PER_UPDATE);
        if (detour.state() == LocalDetour.State.SEARCHING) return;
        var finished = detour;
        detour = null;
        if (finished.state() == LocalDetour.State.FAILED) {
            status = Status.BLOCKED;
            retryAt = updates + RETRY_INTERVAL;
            return;
        }
        int current = currentSpot();
        if (current > finished.start()) {
            unchecked = true;
            return;
        }
        var joined = finished.result();
        accept(new RouteTrace(joined.spots().subList(current, joined.spots().size()),
            joined.traversals().subList(current, joined.traversals().size()), joined.end()), feet, terrain);
    }

    private static boolean clear(DisplayTerrain terrain, WalkabilityEvaluator evaluator, Spot from, Connection connection) {
        return passage(terrain, evaluator, from, connection)
            .filter(points -> NavigationBoundaryClearance.allows(terrain.boundary(), from.position(), points)).isPresent();
    }

    /** The way through a published connection, or empty if it is blocked now. Terrain outside the loaded chunks counts as unchanged. */
    private static Optional<List<Vec3>> passage(DisplayTerrain terrain, WalkabilityEvaluator evaluator, Spot from, Connection connection) {
        Vec3 start = from.position(), end = connection.target().position();
        if (!terrain.world().loaded(new AABB(start, end).inflate(1, 0, 1).expandTowards(0, BODY_HEIGHT, 0)))
            return Optional.of(RouteTrace.passage(start, end, connection.traversal()));
        return switch (connection.traversal()) {
            case WALK -> evaluator.level(start, end) ? Optional.of(List.of(end)) : evaluator.walk(start, end);
            case CLIMB -> evaluator.climb(start, end);
            case JUMP -> evaluator.jump(start, end);
        };
    }
}

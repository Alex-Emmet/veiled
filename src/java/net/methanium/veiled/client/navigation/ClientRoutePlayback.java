package net.methanium.veiled.client.navigation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.methanium.veiled.client.navigation.ClientNavigationService.Status;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRouteProgress;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.minecraft.world.phys.Vec3;

final class ClientRoutePlayback {
    record Join(NavigationRoute connector, RouteWindow window, int waypoint, boolean direct) {}

    NavigationRoute route = NavigationRoute.EMPTY;
    NavigationRouteProgress progress = new NavigationRouteProgress();
    RouteWindow current, next;
    private int repairedPrefix, windowOffset;

    List<Vec3> rejoinGoals(Vec3 position, NavigationObstacles obstacles) {
        var points = route.waypoints();
        int first = firstRejoinWaypoint();
        int end = Math.min(first + 24, rejoinLimit());
        var goals = new ArrayList<Vec3>();
        for (int i = first; i < end; i++) {
            var point = points.get(i);
            if (Math.abs(point.x - position.x) > 2.75 || Math.abs(point.z - position.z) > 2.75
                    || Math.abs(point.y - position.y) > 1.25
                    || !obstacles.allows(point, points.subList(i + 1, Math.min(i + 4, points.size())))) continue;
            goals.add(point);
        }
        return List.copyOf(goals);
    }

    Join directRejoin(Vec3 position, NavigationSeedValidator validator) {
        var join = directRejoin(position, validator, current, route, firstRejoinWaypoint(), rejoinLimit());
        if (join != null || next == null) return join;

        long first = Math.max(0, current.startSegment() + windowOffset + rejoinLimit() - next.startSegment());
        return first >= next.route().waypoints().size() ? null : directRejoin(position, validator, next,
            next.route(), (int) first, next.route().waypoints().size() - (next.last() ? 0 : 1));
    }

    private static Join directRejoin(Vec3 position, NavigationSeedValidator validator, RouteWindow window,
            NavigationRoute route, int first, int limit) {
        var points = route.waypoints();
        NavigationSeedValidator.Seed best = null;
        int waypoint = -1;
        double bestCost = Double.POSITIVE_INFINITY;
        for (int i = first; i < limit; i++) {
            var point = points.get(i);
            if (point.distanceToSqr(position) > bestCost * bestCost) continue;
            var seed = validator.to(point);
            if (seed == null || seed.cost() > bestCost
                    || !validator.allowsPassage(point, points.subList(i + 1, Math.min(i + 4, points.size())))) continue;
            best = seed;
            bestCost = seed.cost();
            waypoint = i;
        }
        if (best == null) return null;

        var connector = new ArrayList<Vec3>(1 + best.passage().size());
        connector.add(position);
        connector.addAll(best.passage());
        return new Join(new NavigationRoute(connector, Collections.nCopies(best.passage().size(), best.traversal())), window, waypoint, true);
    }

    Join searchedJoin(NavigationRoute connector) {
        if (connector.waypoints().isEmpty()) return null;
        var point = connector.waypoints().getLast();
        for (int i = firstRejoinWaypoint(); i < rejoinLimit(); i++) {
            if (route.waypoints().get(i).equals(point)) return new Join(connector, current, i, false);
        }
        return null;
    }

    private int firstRejoinWaypoint() {
        return Math.max(repairedPrefix, progress.segmentIndex() + (progress.fraction() > 0 ? 1 : 0));
    }

    private int rejoinLimit() {
        return route.waypoints().size() - (current != null && !current.last() ? 1 : 0);
    }

    NavigationRoute splice(Join join) {
        var suffix = join.window() == current ? route : join.window().route();
        var connector = join.connector();
        var points = new ArrayList<>(connector.waypoints());
        points.addAll(suffix.waypoints().subList(join.waypoint() + 1, suffix.waypoints().size()));
        if (points.size() > NavigationRoute.MAX_WAYPOINTS) return NavigationRoute.EMPTY;
        var types = new ArrayList<>(connector.segments());
        types.addAll(suffix.segments().subList(join.waypoint(), suffix.segments().size()));
        return new NavigationRoute(points, types);
    }

    void repair(NavigationRoute repaired, NavigationRouteProgress projection, Join join) {
        if (join.window() != current) {
            current = join.window();
            next = null;
            windowOffset = 0;
        }
        repairedPrefix = join.connector().segments().size();
        windowOffset += join.waypoint() - repairedPrefix;
        route = repaired;
        progress = projection;
    }

    boolean repaired() { return repairedPrefix != 0 || windowOffset != 0; }

    int windowProgress() { return Math.max(0, progress.segmentIndex() + windowOffset); }

    Status elevationStatus() {
        var start = progress.pointOn(route);
        int first = progress.segmentIndex();
        double rise = 0;
        for (int i = first; i < Math.min(first + 5, route.segments().size()); i++) {
            var end = route.waypoints().get(i + 1);
            if (end.subtract(start).horizontalDistanceSqr() > 9) break;
            if (route.segments().get(i) != TraversalType.JUMP) {
                rise = end.y - start.y;
                if (route.segments().get(i) == TraversalType.CLIMB && Math.abs(rise) > .1)
                    return rise > 0 ? Status.ASCEND : Status.DESCEND;
            }
        }
        if (rise >= 1) return Status.ASCEND;
        if (rise <= -1) return Status.DESCEND;
        return Status.NONE;
    }

    Vec3 upcomingLanding() {
        var segments = route.segments();
        int start = progress.segmentIndex();
        for (int i = start; i < Math.min(segments.size(), start + 5); i++) {
            if (segments.get(i) != TraversalType.JUMP) continue;
            do { i++; } while (i < segments.size() && segments.get(i) == TraversalType.JUMP);
            return route.waypoints().get(i);
        }
        return null;
    }

    boolean advance(Vec3 position) {
        return advance(position, false);
    }

    boolean advance(Vec3 position, boolean airborne) {
        if (next == null || progress.segmentIndex() < repairedPrefix) return false;
        long global = Math.addExact(current.startSegment(), windowProgress());
        long local = Math.subtractExact(global, next.startSegment());
        if (next.route().segments().isEmpty()) {
            if (!next.last() || local != 0) return false;
            progress.moveTo(0, 0);
        } else {
            if (local < 0 || local >= next.route().segments().size()) return false;
            progress.moveTo(Math.toIntExact(local), progress.fraction());
        }
        route = next.route();
        repairedPrefix = windowOffset = 0;
        current = next;
        next = null;
        progress.update(route, position, airborne);
        return true;
    }

    boolean continuationPending() {
        return current != null && !current.last() && next == null
            && (route.segments().isEmpty() || progress.segmentIndex() == route.segments().size() - 1 && progress.fraction() >= .98);
    }

    long retainedUnits() {
        long units = route.waypoints().size() + (long) route.segments().size();
        if (current != null && route != current.route())
            units += current.route().waypoints().size() + current.route().segments().size();
        if (next != null) units += next.route().waypoints().size() + next.route().segments().size();
        return units;
    }

    void clear() {
        route = NavigationRoute.EMPTY;
        repairedPrefix = windowOffset = 0;
        current = next = null;
        progress.reset();
    }
}

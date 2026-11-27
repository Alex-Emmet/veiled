package net.methanium.veiled.client.navigation;

import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRouteProgress;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.minecraft.world.phys.Vec3;

final class ClientRoutePlayback {
    NavigationRoute route = NavigationRoute.EMPTY;
    NavigationRouteProgress progress = new NavigationRouteProgress();
    RouteWindow current, next;

    boolean advance(Vec3 position) {
        if (next == null) return false;
        long global = Math.addExact(current.startSegment(), progress.segmentIndex());
        long local = Math.subtractExact(global, next.startSegment());
        if (next.route().segments().isEmpty()) {
            if (!next.last() || local != 0) return false;
            progress.moveTo(0, 0);
        } else {
            if (local < 0 || local >= next.route().segments().size()) return false;
            progress.moveTo(Math.toIntExact(local), progress.fraction());
        }
        route = next.route();
        current = next;
        next = null;
        progress.update(route, position);
        return true;
    }

    boolean continuationPending() {
        return current != null && !current.last() && next == null
            && (route.segments().isEmpty() || progress.segmentIndex() == route.segments().size() - 1 && progress.fraction() >= .98);
    }

    long retainedUnits() {
        long units = route.waypoints().size() + (long) route.segments().size();
        if (next != null) units += next.route().waypoints().size() + next.route().segments().size();
        return units;
    }

    void clear() {
        route = NavigationRoute.EMPTY;
        current = next = null;
        progress.reset();
    }
}

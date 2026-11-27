package net.methanium.veiled.infrastructure.navigation.search;

import java.util.Objects;

public record RouteWindow(NavigationRoute route, long startSegment, double startDistance, boolean last) {
    public RouteWindow {
        Objects.requireNonNull(route);
        if (route.waypoints().isEmpty() || startSegment < 0 || !Double.isFinite(startDistance) || startDistance < 0)
            throw new IllegalArgumentException("Invalid route window");
    }

    public boolean shouldPrefetch(int displayedSegment) {
        return !last && displayedSegment >= route.segments().size() - 24;
    }
}

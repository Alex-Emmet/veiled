package net.methanium.veiled.infrastructure.navigation.search;

import java.util.Objects;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;

public record RouteWindow(NavigationRoute route, long startSegment, double startDistance, boolean last) {
    public RouteWindow {
        Objects.requireNonNull(route);
        if (route.waypoints().isEmpty() || startSegment < 0 || !Double.isFinite(startDistance) || startDistance < 0)
            throw new IllegalArgumentException("Invalid route window");
    }

    public boolean shouldPrefetch(int displayedSegment, double fraction) {
        if (last) return false;

        double seconds = 0;
        for (int segment = route.segments().size() - 1; segment >= displayedSegment; segment--) {
            double speed = route.segments().get(segment) == TraversalType.CLIMB ? 2.5 : 6;
            double length = route.segmentVector(segment).length();
            seconds += length * (segment == displayedSegment ? 1 - fraction : 1) / speed;
            if (seconds > 2) return false;
        }
        return true;
    }
}

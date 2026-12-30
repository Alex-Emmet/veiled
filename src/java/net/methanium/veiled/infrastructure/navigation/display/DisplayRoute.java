package net.methanium.veiled.infrastructure.navigation.display;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.spatial.navigation.NavigationRoute;

/**
 * Straight legs between the corners of a path. {@code stations} holds the display distance of every original waypoint.
 * Distances stay continuous when a later path keeps these corners.
 */
public record DisplayRoute(NavigationRoute route, double startDistance, List<Double> stations) {
    public DisplayRoute {
        stations = List.copyOf(stations);
    }

    /** Shows a path as it is. */
    public static DisplayRoute of(NavigationRoute path) {
        var stations = new ArrayList<Double>();
        double distance = 0;
        for (int i = 0; i < path.waypoints().size(); i++) {
            if (i > 0) distance += path.segmentVector(i - 1).length();
            stations.add(distance);
        }
        return new DisplayRoute(path, 0, stations);
    }

    /** Maps a position on an original segment to its distance along the display route. */
    public double distance(int segment, double fraction) {
        double from = stations.get(segment);
        return from + (stations.get(Math.min(segment + 1, stations.size() - 1)) - from) * fraction;
    }

    /** The distance at which a display leg starts. */
    public double legStart(int leg) {
        double distance = startDistance;
        for (int i = 0; i < leg; i++) distance += route.segmentVector(i).length();
        return distance;
    }
}

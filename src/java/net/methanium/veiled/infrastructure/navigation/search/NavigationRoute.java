package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.List;
import net.minecraft.world.phys.Vec3;

public record NavigationRoute(List<Vec3> waypoints, List<TraversalType> segments) {
    public static final int MAX_WAYPOINTS = 4096;
    public static final NavigationRoute EMPTY = new NavigationRoute(List.of(), List.of());

    public NavigationRoute {
        waypoints = List.copyOf(waypoints);
        segments = List.copyOf(segments);
        if (waypoints.size() > MAX_WAYPOINTS || waypoints.stream().anyMatch(point -> point == null
                || !Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)))
            throw new IllegalArgumentException("Invalid navigation waypoints");
        if (segments.size() != Math.max(0, waypoints.size() - 1)) throw new IllegalArgumentException("Invalid navigation segments");
        if (segments.stream().anyMatch(java.util.Objects::isNull)) throw new IllegalArgumentException("Invalid navigation segments");
    }

    public NavigationRoute(List<Vec3> waypoints) {
        this(waypoints, java.util.Collections.nCopies(Math.max(0, waypoints.size() - 1), TraversalType.WALK));
    }

    public Vec3 segmentVector(int index) {
        return waypoints.get(index + 1).subtract(waypoints.get(index));
    }

    public double distanceSquared(Vec3 point) {
        double nearest = Double.POSITIVE_INFINITY;
        for (int i = 0; i < waypoints.size(); i++) {
            Vec3 a = waypoints.get(i);
            Vec3 b = waypoints.get(Math.min(i + 1, waypoints.size() - 1));
            Vec3 edge = b.subtract(a);
            double t = edge.lengthSqr() == 0 ? 0 : Math.clamp(point.subtract(a).dot(edge) / edge.lengthSqr(), 0, 1);
            nearest = Math.min(nearest, point.distanceToSqr(a.add(edge.scale(t))));
        }
        return nearest;
    }
}

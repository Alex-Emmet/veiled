package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import net.minecraft.world.phys.Vec3;

/** Forward-only cursor projected onto nearby route segments. */
public final class NavigationRouteProgress {
    private int segmentIndex;
    private double fraction;
    private double distanceSquared = Double.POSITIVE_INFINITY;
    public int segmentIndex() { return segmentIndex; }
    public double fraction() { return fraction; }
    public double distanceSquared() { return distanceSquared; }
    public void reset() { segmentIndex = 0; fraction = 0; distanceSquared = Double.POSITIVE_INFINITY; }

    public void moveTo(int segment, double position) {
        if (segment < 0 || !Double.isFinite(position) || position < 0 || position > 1)
            throw new IllegalArgumentException("Invalid route progress");
        segmentIndex = segment;
        fraction = position;
    }

    public void update(NavigationRoute route, Vec3 player) {
        var points = route.waypoints();
        if (points.size() < 2) {
            segmentIndex = 0; fraction = 0;
            distanceSquared = points.isEmpty() ? Double.POSITIVE_INFINITY : player.distanceToSqr(points.getFirst());
            return;
        }
        int end = Math.min(points.size() - 1, segmentIndex + 5);
        double closest = Double.POSITIVE_INFINITY;
        int bestSegment = segmentIndex;
        double bestFraction = fraction;
        for (int i = segmentIndex; i < end; i++) {
            Vec3 a = points.get(i), delta = points.get(i + 1).subtract(a);
            double length = delta.lengthSqr();
            double t = length == 0 ? 0 : Math.clamp(player.subtract(a).dot(delta) / length, 0, 1);
            double distance = player.distanceToSqr(a.add(delta.scale(t)));
            if (distance < closest) { closest = distance; bestSegment = i; bestFraction = t; }
        }
        if (bestSegment > segmentIndex || bestFraction >= fraction) {
            segmentIndex = bestSegment; fraction = bestFraction;
            if (fraction >= .98 && segmentIndex + 1 < points.size() - 1) { segmentIndex++; fraction = 0; }
        }
        distanceSquared = closest;
    }
}

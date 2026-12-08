package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.ArrayList;
import java.util.Objects;
import java.util.function.BiPredicate;
import net.minecraft.world.phys.Vec3;

/** Bounded greedy route simplification. Callers must validate walking-only shortcuts. */
public final class NavigationRouteSmoother {
    private static final double MAX_SHORTCUT_DISTANCE = 8;
    private static final int MAX_CHECKS = 256;

    public NavigationRoute smooth(NavigationRoute route, BiPredicate<Vec3, Vec3> validator) {
        Objects.requireNonNull(validator);
        var points = route.waypoints();
        if (points.size() <= 2) return route;
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.NAVIGATION_SMOOTHING)) {
            var output = new ArrayList<Vec3>();
            var segments = new ArrayList<TraversalType>();
            int current = 0, checks = 0;
            output.add(points.getFirst());
            while (current < points.size() - 1) {
                int next = current + 1;
                for (int candidate = next + 1; candidate < points.size() && checks < MAX_CHECKS; candidate++) {
                    boolean walking = true;
                    for (int segment = current; segment < candidate; segment++) {
                        if (route.segments().get(segment) != TraversalType.WALK) { walking = false; break; }
                    }
                    if (!walking) break;
                    if (points.get(current).distanceTo(points.get(candidate)) > MAX_SHORTCUT_DISTANCE) break;
                    checks++;
                    net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                        net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_SMOOTHING_CHECKS, 1);
                    if (!validator.test(points.get(current), points.get(candidate))) break;
                    next = candidate;
                }
                segments.add(next == current + 1 ? route.segments().get(current) : TraversalType.WALK);
                output.add(points.get(next));
                current = next;
            }
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_DIAGONAL_EDGES,
                Math.max(0, points.size() - output.size()));
            return new NavigationRoute(output, segments);
        }
    }
}

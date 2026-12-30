package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import org.junit.jupiter.api.Test;

final class NavigationPathRendererTest {
    @Test
    void firstDrawTimingRequiresThePendingRouteAndCountsOnlyOnce() {
        var registry = PerformanceRegistry.shared;
        var stage = PerformanceStage.NAVIGATION_FIRST_DRAW;
        var before = registry.snapshot().wall();
        var drawWait = PerformanceStage.NAVIGATION_ROUTE_DRAW_WAIT;
        long acceptedAt = System.nanoTime();
        NavigationPathRenderer.trackFirstDraw(2, 3, acceptedAt - 5_000_000, acceptedAt, stage);
        NavigationPathRenderer.routeDrawn(1, 3);
        NavigationPathRenderer.routeDrawn(2, 2);
        assertEquals(before.get(stage).count(), registry.snapshot().wall().get(stage).count());
        assertEquals(before.get(drawWait).count(), registry.snapshot().wall().get(drawWait).count());

        NavigationPathRenderer.routeDrawn(2, 3);
        NavigationPathRenderer.routeDrawn(2, 3);
        var after = registry.snapshot().wall();
        assertEquals(before.get(stage).count() + 1, after.get(stage).count());
        assertEquals(before.get(drawWait).count() + 1, after.get(drawWait).count());
        long total = after.get(stage).totalNanos() - before.get(stage).totalNanos();
        long wait = after.get(drawWait).totalNanos() - before.get(drawWait).totalNanos();
        assertEquals(5_000_000, total - wait);
    }
}

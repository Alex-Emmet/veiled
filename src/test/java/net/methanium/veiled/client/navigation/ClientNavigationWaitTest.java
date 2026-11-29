package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import org.junit.jupiter.api.Test;

class ClientNavigationWaitTest {
    @Test void categorizesResumedWaitsAndDiscardsCancelledWaits() {
        var wait = new ClientNavigationWait();
        var registry = new PerformanceRegistry();

        wait.pause(PerformanceStage.NAVIGATION_SEARCH_RESUBMIT_WAIT, 10);
        wait.resume(35, registry);
        wait.resume(55, registry);
        wait.pause(PerformanceStage.NAVIGATION_DEPENDENCY_WAIT, 100);
        wait.resume(250, registry);
        wait.pause(PerformanceStage.NAVIGATION_DEPENDENCY_WAIT, 300);
        wait.clear();
        wait.resume(900, registry);

        var wall = registry.snapshot().wall();
        assertEquals(1, wall.get(PerformanceStage.NAVIGATION_SEARCH_RESUBMIT_WAIT).count());
        assertEquals(25, wall.get(PerformanceStage.NAVIGATION_SEARCH_RESUBMIT_WAIT).totalNanos());
        assertEquals(1, wall.get(PerformanceStage.NAVIGATION_DEPENDENCY_WAIT).count());
        assertEquals(150, wall.get(PerformanceStage.NAVIGATION_DEPENDENCY_WAIT).totalNanos());
    }
}

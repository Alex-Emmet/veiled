package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

final class NavigationSurfaceCacheTest {
    private static final Vec3 A = new Vec3(0, 0, 0);
    private static final Vec3 B = new Vec3(2, 0, 0);
    private static final Vec3 C = new Vec3(2, 0, 2);
    private static final Vec3 D = new Vec3(2, 2, 2);
    private static final Vec3 E = new Vec3(4, 2, 2);

    @Test
    void firstDrawTimingRequiresThePendingRouteAndCountsOnlyOnce() {
        var registry = PerformanceRegistry.shared;
        var stage = PerformanceStage.NAVIGATION_FIRST_DRAW;
        var before = registry.snapshot().wall();
        var drawWait = PerformanceStage.NAVIGATION_ROUTE_DRAW_WAIT;
        var current = new NavigationSurfaceCache.GeometryKey(1, 2, 3, 4, RouteSurface.HALF_WIDTH);
        long acceptedAt = System.nanoTime();
        NavigationPathRenderer.trackFirstDraw(current.context(), current.acceptedRoute(), acceptedAt - 5_000_000, acceptedAt, stage);
        NavigationPathRenderer.routeDrawn(new NavigationSurfaceCache.GeometryKey(1, 1, 3, 4, RouteSurface.HALF_WIDTH));
        NavigationPathRenderer.routeDrawn(new NavigationSurfaceCache.GeometryKey(1, 2, 2, 4, RouteSurface.HALF_WIDTH));
        assertEquals(before.get(stage).count(), registry.snapshot().wall().get(stage).count());
        assertEquals(before.get(drawWait).count(), registry.snapshot().wall().get(drawWait).count());

        NavigationPathRenderer.routeDrawn(current);
        NavigationPathRenderer.routeDrawn(current);
        var after = registry.snapshot().wall();
        assertEquals(before.get(stage).count() + 1, after.get(stage).count());
        assertEquals(before.get(drawWait).count() + 1, after.get(drawWait).count());
        long total = after.get(stage).totalNanos() - before.get(stage).totalNanos();
        long wait = after.get(drawWait).totalNanos() - before.get(drawWait).totalNanos();
        assertEquals(5_000_000, total - wait);
    }

    @Test
    void compatibleExtensionCarriesProgressAndPriorCrossSectionUntilTheNewMeshIsReady() {
        var initial = input(7, 1, 0, 0, List.of(A, B, C, D));
        var previous = RouteSurface.build(initial.route(), 0, RouteSurface.HALF_WIDTH);
        var next = input(7, 2, 1, 2, List.of(B, C, D, E));
        var extension = NavigationSurfaceCache.extension(new NavigationSurfaceCache.Ready(initial, previous), next);

        assertNotNull(extension);
        assertEquals(1, extension.progressOffset());
        assertEquals(4, extension.coverageEnd());
        var replacement = RouteSurface.build(next.route(), 2, RouteSurface.HALF_WIDTH, previous.before(extension.progressOffset()));
        assertEquals(previous.distance(1, .25), replacement.distance(0, .25));
        var oldBody = previous.sections().stream().filter(section -> section.start() == 2 && section.end() > 2).findFirst().orElseThrow();
        var newBody = replacement.sections().getFirst();
        assertEquals(oldBody.origin(), newBody.origin());
        assertEquals(previous.vertices().get(previous.index(oldBody.firstIndex())),
            replacement.vertices().get(replacement.index(newBody.firstIndex())));
    }

    @Test
    void sameTargetStyleAndOverlapCannotAuthorizeAnEarlierRouteGenerationOrChangedTraversal() {
        var initial = input(7, 1, 0, 0, List.of(A, B, C, D));
        var mesh = RouteSurface.build(initial.route(), 0, RouteSurface.HALF_WIDTH);
        var previous = new NavigationSurfaceCache.Ready(initial, mesh);

        assertNull(NavigationSurfaceCache.extension(previous, input(8, 2, 1, 2, List.of(B, C, D, E))));
        assertNull(NavigationSurfaceCache.extension(previous, input(7, 2, 1, 2.1, List.of(B, C, D, E))));
        assertNull(NavigationSurfaceCache.extension(previous, input(7, 2, 1, 2, List.of(B, C.add(0, .1, 0), D, E))));
        var updated = input(7, 2, 1, 2, List.of(B, C, D, E));
        var changed = new NavigationRoute(updated.route().waypoints(), List.of(TraversalType.WALK, TraversalType.CLIMB, TraversalType.WALK));
        assertNull(NavigationSurfaceCache.extension(previous, new NavigationSurfaceCache.Input(updated.key(), RouteSupportSnapshot.approximate(changed), 1, 2)));
        var supportCorrection = new RouteSupportSnapshot(updated.route(), List.of(RouteSupportSnapshot.Support.SAMPLED_UP,
            RouteSupportSnapshot.Support.ASSUMED_UP, RouteSupportSnapshot.Support.ASSUMED_UP));
        assertNull(NavigationSurfaceCache.extension(previous, new NavigationSurfaceCache.Input(updated.key(), supportCorrection, 1, 2)));
    }

    @Test
    @Timeout(10)
    void supersededWorkNeverInstallsAndResourceReloadReusesDetachedGeometry() {
        try (var cache = new NavigationSurfaceCache()) {
            var first = input(7, 1, 0, 0, List.of(A, B, C));
            var replacement = input(8, 2, 0, 0, List.of(A, B, D));
            assertNull(cache.select(new NavigationSurfaceCache.Key(first.key(), 0), first));
            var key = new NavigationSurfaceCache.Key(replacement.key(), 0);
            assertNull(cache.select(key, replacement));

            NavigationSurfaceCache.Selection selection;
            while ((selection = cache.select(key, replacement)) == null) Thread.yield();

            assertEquals(key, selection.key());
            assertEquals(2, cache.builds());
            assertEquals(1, cache.stale());
            var reloaded = new NavigationSurfaceCache.Key(replacement.key(), 1);
            var afterReload = cache.select(reloaded, replacement);
            assertEquals(reloaded, afterReload.key());
            assertSame(selection.mesh(), afterReload.mesh());
            assertEquals(2, cache.builds());
            assertNull(cache.select(null, null));
        }
    }

    private static NavigationSurfaceCache.Input input(long generation, long revision, long start, double base, List<Vec3> waypoints) {
        return new NavigationSurfaceCache.Input(new NavigationSurfaceCache.GeometryKey(0, 1, generation, revision, RouteSurface.HALF_WIDTH),
            RouteSupportSnapshot.approximate(new NavigationRoute(waypoints)), start, base);
    }
}

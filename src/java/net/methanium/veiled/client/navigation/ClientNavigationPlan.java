package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchResult;
import net.methanium.veiled.infrastructure.navigation.search.PagedNavigationPlanner;
import net.methanium.veiled.infrastructure.navigation.search.PagedRouteResult;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

record ClientNavigationPlan(long id, ClientNavigationPlan.Binding binding, Vec3 position, NavigationObstacles obstacles,
        PagedNavigationPlanner planner, PathJourneyPlanner roads, ClientNavigationRetirement.Ticket retirement) {
    private static final long CONTINUATION_NANOS = 4_000_000;
    private static final int MAX_SLICES_PER_SUBMISSION = 4;

    Runnable retainWork() { return roads == null ? planner.retainWork() : roads.retainWork(); }
    long retainedUnits() { return roads == null ? planner.retainedUnits() : roads.retainedUnits(); }

    Outcome advance(int budget, RouteWindow previous, boolean warm, Rebase nextStart, NavigationAccessSnapshot access,
            PerformanceStage stage, long submitted) throws IOException {
        PerformanceRegistry.shared.recordQueueWait(stage, System.nanoTime() - submitted);
        try (var ignored = PerformanceTimer.start(stage)) {
            long started = System.nanoTime();
            if (roads != null) {
                var result = roads.advance(budget, previous);
                for (int slice = 1; result instanceof PathJourneyPlanner.Result.Incomplete && canContinue(started, slice); slice++) {
                    result = roads.advance(budget, previous);
                }
                var diagnostic = Veiled.LOGGER.isDebugEnabled() ? roads.progress() : null;
                return new Outcome.Road(result, retainedUnits(), diagnostic);
            }
            planner.access(access.blockedPositions());
            if (warm) {
                boolean finished = planner.prepareReverse(512);
                return new Outcome.Warm(finished, retainedUnits());
            }
            if (nextStart != null) {
                planner.moveStart(position, nextStart.climbing(), nextStart.seed());
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_REBASES, 1);
            }
            var result = planner.searchWindows(budget, previous);
            for (int slice = 1; result instanceof PagedRouteResult.Searching(NavigationSearchResult.Incomplete(var pages))
                    && pages.isEmpty() && canContinue(started, slice); slice++) {
                result = planner.searchWindows(budget, previous);
            }
            return new Outcome.Ordinary(result, retainedUnits());
        }
    }

    private static boolean canContinue(long started, int slices) {
        return slices < MAX_SLICES_PER_SUBMISSION && !Thread.currentThread().isInterrupted()
            && System.nanoTime() - started < CONTINUATION_NANOS;
    }

    void trace(NavigationManifestPayload manifest, long routeGeneration, String stage, Object outcome) {
        Veiled.LOGGER.debug("Navigation request={} context={}/{} target={}/{} artifact={}/{} access={} generation={} stage={} outcome={}",
            id, manifest.contextSequence(), manifest.dimension(), binding.target().targetId(),
            binding.target().targetRevision(), manifest.revision(), manifest.hash(), binding.accessRevision(), routeGeneration, stage, outcome);
    }

    record Binding(GuidanceTarget target, long boundaryGeneration, long accessRevision, ClientLevel level) {
        boolean sameDestination(Binding next) {
            return level == next.level && boundaryGeneration == next.boundaryGeneration && Objects.equals(target, next.target);
        }
    }
    record RouteAttempt(Binding binding, long started) {}
    record Rebase(NavigationSeedGeometry seed, boolean climbing) {}

    sealed interface Outcome {
        long units();
        record Road(PathJourneyPlanner.Result result, long units, PathJourneyPlanner.Progress diagnostic) implements Outcome {}
        record Ordinary(PagedRouteResult result, long units) implements Outcome {}
        record Warm(boolean finished, long units) implements Outcome {}
    }
}

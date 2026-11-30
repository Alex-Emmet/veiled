package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.session.SpatialWorkOwner;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.infrastructure.navigation.search.NavigationDeadline;
import net.methanium.veiled.infrastructure.navigation.search.NavigationPlanWork;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchResult;
import net.methanium.veiled.infrastructure.navigation.search.PagedNavigationPlanner;
import net.methanium.veiled.infrastructure.navigation.search.PagedRouteResult;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

record ClientNavigationPlan(long id, Binding binding, Vec3 position, ClientNavigationObservation observation, Owner owner) {
    private static final long CONTINUATION_NANOS = 4_000_000;
    private static final int MAX_SLICES_PER_SUBMISSION = 4;

    sealed interface Backend permits Physical, Authored {
        NavigationPlanWork planner();
    }

    record Physical(PagedNavigationPlanner planner) implements Backend {}
    record Authored(PathJourneyPlanner planner) implements Backend {}

    static final class Owner {
        private final Backend backend;
        private final ClientNavigationRetirement.Ticket ticket;
        private final NavigationAccounting.Charge charge;
        private CompletableFuture<Void> settled;

        Owner(Backend backend, ClientNavigationRetirement.Ticket ticket, NavigationAccounting accounting) {
            this.backend = backend;
            this.ticket = ticket;
            charge = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, backend.planner().retainedUnits());
        }

        CompletableFuture<Void> retire(long request) {
            if (settled == null) settled = ticket.retire(request, backend.planner()::retire, charge::close);
            return settled;
        }
    }

    boolean physical() { return owner.backend instanceof Physical; }
    Runnable retainWork() { return owner.backend.planner().retainWork(); }
    void resize(long units) { owner.charge.resize(units); }
    CompletableFuture<Void> retire() { return owner.retire(id); }

    Outcome advance(int budget, RouteWindow previous, boolean warm, Rebase nextStart, NavigationAccessSnapshot access,
            PerformanceStage stage, long submitted, Runnable checkpoint) throws IOException {
        PerformanceRegistry.shared.recordQueueWait(stage, System.nanoTime() - submitted);
        var deadline = new NavigationDeadline(System::nanoTime, CONTINUATION_NANOS, checkpoint);
        try (var ignored = PerformanceTimer.start(stage)) {
            if (owner.backend instanceof Authored(var roads)) {
                var result = roads.advance(budget, previous, deadline);
                for (int slice = 1; result instanceof PathJourneyPlanner.Result.Incomplete && slice < MAX_SLICES_PER_SUBMISSION && deadline.canStartStep(); slice++) {
                    result = roads.advance(budget, previous, deadline);
                }
                var diagnostic = Veiled.LOGGER.isDebugEnabled() ? roads.progress() : null;
                return new Outcome.Road(result, roads.retainedUnits(), diagnostic);
            }
            var planner = ((Physical) owner.backend).planner();
            planner.access(access.blockedPositions());
            if (warm) {
                boolean finished = planner.prepareReverse(512, deadline);
                return new Outcome.Warm(finished, planner.retainedUnits());
            }
            if (nextStart != null) {
                planner.moveStart(position, nextStart.climbing(), nextStart.seed());
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_REBASES, 1);
            }
            var result = planner.searchWindows(budget, previous, deadline);
            for (int slice = 1; result instanceof PagedRouteResult.Searching(NavigationSearchResult.Incomplete(var pages))
                    && pages.isEmpty() && slice < MAX_SLICES_PER_SUBMISSION && deadline.canStartStep(); slice++) {
                result = planner.searchWindows(budget, previous, deadline);
            }
            return new Outcome.Ordinary(result, planner.retainedUnits());
        } finally {
            var counter = physical() ? PerformanceCounter.NAVIGATION_PHYSICAL_SLICE_WORK : PerformanceCounter.NAVIGATION_ROAD_SLICE_WORK;
            PerformanceRegistry.shared.add(counter, deadline.work());
            long overshoot = deadline.overshoot();
            if (overshoot > 0) PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_SLICE_OVERSHOOT, overshoot);
        }
    }

    void trace(NavigationManifestPayload manifest, long routeGeneration, String stage, Object outcome) {
        Veiled.LOGGER.debug("Navigation request={} context={}/{} target={}/{} artifact={}/{} access={} generation={} stage={} outcome={}",
            id, manifest.contextSequence(), manifest.dimension(), binding.target().targetId(),
            binding.target().targetRevision(), manifest.revision(), manifest.hash(), binding.accessRevision(), routeGeneration, stage, outcome);
    }

    record Submission(ClientNavigationPlan plan, SpatialWorkOwner owner, NavigationAccessSnapshot access, RouteWindow previous) {}
    sealed interface Admission permits InitialAdmission, RebaseAdmission { Binding binding(); }
    record InitialAdmission(Binding binding) implements Admission {}
    record RebaseAdmission(Binding binding, ClientNavigationPlan source) implements Admission {}

    sealed interface Terminal permits Negative, Failed {
        Binding binding();
        Vec3 position();
    }
    enum NegativeKind { NO_START, UNREACHABLE }
    record Negative(Binding binding, Vec3 position, long observation, NegativeKind kind) implements Terminal {}
    record Failed(Binding binding, Vec3 position, Throwable failure) implements Terminal {}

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

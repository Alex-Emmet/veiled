package net.methanium.veiled.client.navigation;

import net.methanium.veiled.client.navigation.ClientNavigationPlan.Outcome;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner.SelectionProgress;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.path.RoadTail;
import net.methanium.veiled.infrastructure.navigation.path.RouteGuarantee;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;

/**
 * What one navigation request did: why it started, which backend and attachment it used, whether it followed the
 * destination policy or reused an earlier road tail, and why it fell back to physical routing. Planner fields stay null
 * until the planner reports them. The guarantee tells guidance from a validated prefix apart from a fully checked route.
 */
public record NavigationRequestDiagnostics(long request, NavigationRoutingPolicy routingPolicy, Backend backend,
        RestartReason restart, PhysicalFallback physicalFallback, String stage, String attachment,
        boolean destinationPolicy, String roadFallback, RoadTail.Use tail, RouteGuarantee guarantee, SelectionProgress selection,
        String outcome, Timing timing) {
    public enum Backend { PHYSICAL, AUTHORED, CERTIFIED }

    public record Timing(int slices, long queueNanos, long searchNanos, long resultWaitNanos,
            int roadWaits, long roadWaitNanos, int physicalWaits, long physicalWaitNanos,
            int resubmits, long resubmitNanos) {}

    public enum RestartReason {
        INITIAL,
        // The player moved while planning and the new request keeps the earlier road tail, rebuilding only the attachment.
        ORIGIN_MOVED_ATTACHMENT_ONLY,
        // The player moved before any road tail was selected, so the new request plans its road part again.
        ORIGIN_MOVED,
        // The player moved after the earlier tail met a blocked passage, so it was discarded.
        TAIL_INVALIDATED,
        PHYSICAL_REBASE,
        ROAD_RETRY,
        TERMINAL_RETRY
    }

    public enum PhysicalFallback { NO_AUTHORED_BACKEND, AUTHORED_UNAVAILABLE, ADOPTION_REJECTED, NO_START_RETRY }

    NavigationRequestDiagnostics planned(String stage, String attachment, boolean destinationPolicy, String roadFallback,
            RoadTail.Use tail, RouteGuarantee guarantee, SelectionProgress selection) {
        return new NavigationRequestDiagnostics(request, routingPolicy, backend, restart, physicalFallback, stage, attachment,
            destinationPolicy, roadFallback, tail, guarantee, selection, outcome, timing);
    }

    NavigationRequestDiagnostics outcome(String outcome) {
        return new NavigationRequestDiagnostics(request, routingPolicy, backend, restart, physicalFallback, stage, attachment,
            destinationPolicy, roadFallback, tail, guarantee, selection, outcome, timing);
    }

    NavigationRequestDiagnostics timed(Timing timing) {
        return new NavigationRequestDiagnostics(request, routingPolicy, backend, restart, physicalFallback, stage, attachment,
            destinationPolicy, roadFallback, tail, guarantee, selection, outcome, timing);
    }

    static final class Tracker {
        private RestartReason restart = RestartReason.INITIAL;
        private PhysicalFallback fallback;
        private NavigationRequestDiagnostics diagnostics;

        NavigationRequestDiagnostics current() { return diagnostics; }
        void restart(RestartReason reason) { restart = reason; }
        void fallback(PhysicalFallback reason) { fallback = reason; }

        void arrived() {
            if (diagnostics != null) diagnostics = diagnostics.outcome("arrived");
        }

        void reset() {
            restart = RestartReason.INITIAL;
            fallback = null;
        }

        void start(ClientNavigationPlan plan, boolean authored) {
            var reason = authored ? null : fallback != null ? fallback : PhysicalFallback.NO_AUTHORED_BACKEND;
            diagnostics = plan.diagnostics(restart, reason);
            restart = RestartReason.INITIAL;
            fallback = null;
        }

        void rebased(ClientNavigationPlan plan) {
            diagnostics = plan.diagnostics(RestartReason.PHYSICAL_REBASE, physicalReason());
        }

        void restartAttachment(ClientNavigationPlan plan, boolean reusable, NavigationManifestPayload manifest, long generation) {
            boolean invalidated = diagnostics != null && diagnostics.request() == plan.id() && diagnostics.tail() == RoadTail.Use.INVALIDATED;
            restart = reusable ? RestartReason.ORIGIN_MOVED_ATTACHMENT_ONLY
                : invalidated ? RestartReason.TAIL_INVALIDATED : RestartReason.ORIGIN_MOVED;
            plan.trace(manifest, generation, "search origin moved", restart);
            note(plan, "restarted " + restart);
        }

        void observe(ClientNavigationPlan request, Outcome outcome, NavigationManifestPayload manifest, long generation) {
            if (diagnostics == null || diagnostics.request() != request.id()) return;
            var stage = switch (outcome) {
                case Outcome.Road(var result, var ignored, var unused) -> result.getClass().getSimpleName();
                case Outcome.Ordinary(var result, var ignored) -> result.getClass().getSimpleName();
                case Outcome.Proven ignored -> "Ready";
                case Outcome.Problem(var problem, var ignored) -> problem.getClass().getSimpleName();
                case Outcome.Warm ignored -> diagnostics.outcome();
            };
            var next = request.diagnose(diagnostics).outcome(stage);
            if (next.selection() != null && next.selection().minimumNanos() != null
                    && (diagnostics.selection() == null || diagnostics.selection().minimumNanos() == null))
                PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_FIRST_MINIMUM, next.selection().minimumNanos());
            if (!next.equals(diagnostics)) request.trace(manifest, generation, "diagnostics", next);
            diagnostics = next;
        }

        void note(ClientNavigationPlan request, String outcome) {
            if (diagnostics != null && diagnostics.request() == request.id()) diagnostics = diagnostics.outcome(outcome);
        }

        PhysicalFallback physicalReason() { return diagnostics == null ? null : diagnostics.physicalFallback(); }
    }
}

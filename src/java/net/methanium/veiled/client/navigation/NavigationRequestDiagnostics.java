package net.methanium.veiled.client.navigation;

import net.methanium.veiled.client.navigation.ClientNavigationPlan.Binding;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Outcome;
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
        boolean destinationPolicy, String roadFallback, RoadTail.Use tail, RouteGuarantee guarantee, String outcome) {
    public enum Backend { PHYSICAL, AUTHORED, CERTIFIED }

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
            RoadTail.Use tail, RouteGuarantee guarantee) {
        return new NavigationRequestDiagnostics(request, routingPolicy, backend, restart, physicalFallback, stage, attachment,
            destinationPolicy, roadFallback, tail, guarantee, outcome);
    }

    NavigationRequestDiagnostics outcome(String outcome) {
        return new NavigationRequestDiagnostics(request, routingPolicy, backend, restart, physicalFallback, stage, attachment,
            destinationPolicy, roadFallback, tail, guarantee, outcome);
    }

    static final class Tracker {
        private record CachedTail(Binding binding, RoadTail tail) {}

        private CachedTail tail;
        private RestartReason restart = RestartReason.INITIAL;
        private PhysicalFallback fallback;
        private NavigationRequestDiagnostics diagnostics;

        NavigationRequestDiagnostics current() { return diagnostics; }
        void restart(RestartReason reason) { restart = reason; }
        void fallback(PhysicalFallback reason) { fallback = reason; }
        void clearTail() { tail = null; }

        void arrived() {
            if (diagnostics != null) diagnostics = diagnostics.outcome("arrived");
        }

        void reset() {
            clearTail();
            restart = RestartReason.INITIAL;
            fallback = null;
        }

        RoadTail reusableTail(Binding binding) {
            return tail != null && tail.binding().equals(binding) ? tail.tail() : null;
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

        // Movement while planning discards only the attachment; the selected road tail stays cached for the next pose.
        void restartAttachment(ClientNavigationPlan plan, NavigationManifestPayload manifest, long generation) {
            var selected = plan.tail();
            boolean invalidated = diagnostics != null && diagnostics.request() == plan.id() && diagnostics.tail() == RoadTail.Use.INVALIDATED;
            if (selected != null) tail = new CachedTail(plan.binding(), selected);
            else if (invalidated) tail = null;
            restart = tail != null && tail.binding().equals(plan.binding()) ? RestartReason.ORIGIN_MOVED_ATTACHMENT_ONLY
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
            if (next.tail() == RoadTail.Use.INVALIDATED) tail = null;
            if (!next.equals(diagnostics)) request.trace(manifest, generation, "diagnostics", next);
            diagnostics = next;
        }

        void note(ClientNavigationPlan request, String outcome) {
            if (diagnostics != null && diagnostics.request() == request.id()) diagnostics = diagnostics.outcome(outcome);
        }

        PhysicalFallback physicalReason() { return diagnostics == null ? null : diagnostics.physicalFallback(); }
    }
}

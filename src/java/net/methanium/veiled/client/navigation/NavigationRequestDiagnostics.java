package net.methanium.veiled.client.navigation;

import net.methanium.veiled.infrastructure.navigation.path.RoadTail;
import net.methanium.veiled.infrastructure.navigation.path.RouteGuarantee;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;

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
}

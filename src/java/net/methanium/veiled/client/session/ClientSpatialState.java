package net.methanium.veiled.client.session;

import net.methanium.veiled.client.cartography.*;
import net.methanium.veiled.client.navigation.*;

import net.methanium.veiled.client.*;

import net.methanium.veiled.spatial.*;

public final class ClientSpatialState {
    private static final SpatialContextCursor context = new SpatialContextCursor();
    private static final GuidanceCursor guidance = new GuidanceCursor();
    private static long sequence, connectionEpoch;
    private static ClientCleanupScope scope;
    private ClientSpatialState() {}
    public static SpatialContextView context() { return context.context().orElse(null); }
    public static GuidanceTarget target() { return guidance.target().orElse(null); }
    public static long sequence() { return sequence; }
    public static long connectionEpoch() { return connectionEpoch; }
    static ClientCleanupScope scope() { return scope; }
    public static boolean matches(SpatialContextId id, long expectedSequence) { return context.matches(id, expectedSequence); }
    public static void receive(SpatialContextUpdate next) {
        var acceptance = context.accept(next);
        if (acceptance == SpatialContextCursor.Acceptance.CONFLICT) {
            net.methanium.veiled.Veiled.LOGGER.error("Conflicting spatial context sequence {}", next.contextSequence());
        }
        if (acceptance != SpatialContextCursor.Acceptance.CHANGED) return;
        closeScope();
        ClientPortalPolicyState.contextChanged();
        if (context.context().isPresent()) {
            scope = ClientFeatureLifecycles.newScope();
            scope.own("NavigationGraphReceiver", NavigationGraphReceiver::clear);
        }
        sequence = next.contextSequence();
        guidance.clear();
        // A new context's restrictions are unknown until the server supplies them.
        net.methanium.veiled.client.boundary.ClientBoundaryState.clear();
        ClientLobbyDestinationState.clear();
        ClientLobbyTutorialState.clear();
        ClientLiveCartographyState.clear();
        net.methanium.veiled.client.voice.VeiledSpatialVoice.reset();
    }
    public static void receive(GuidanceUpdate next) {
        var acceptance = guidance.accept(context, next);
        if (acceptance == SpatialContextCursor.Acceptance.CHANGED) NavigationPathRenderer.clear();
        if (acceptance == SpatialContextCursor.Acceptance.CONFLICT)
            net.methanium.veiled.Veiled.LOGGER.error("Conflicting guidance revision {}", next.targetRevision());
    }
    public static void receive(BoundaryUpdate next) {
        long generation = net.methanium.veiled.client.boundary.ClientBoundaryState.generation();
        net.methanium.veiled.client.boundary.ClientBoundaryState.receive(context, next);
        if (generation != net.methanium.veiled.client.boundary.ClientBoundaryState.generation())
            ClientNavigationService.boundaryChanged();
    }
    public static void receive(BoundaryUpdate next, net.methanium.veiled.position.boundary.CompiledMovementPlan plan) {
        if (net.methanium.veiled.client.boundary.ClientBoundaryState.receiveCompiled(context, next, plan))
            ClientNavigationService.boundaryChanged();
    }

    public static void disconnected() {
        closeScope();
        connectionEpoch++; sequence = 0; context.disconnected(); guidance.clear();
        ClientLobbyDestinationState.clear();
        ClientLobbyTutorialState.clear();
        ClientLiveCartographyState.disconnected();
        net.methanium.veiled.client.boundary.ClientBoundaryState.clear();
    }

    private static void closeScope() {
        var previous = scope;
        scope = null;
        if (previous != null) previous.close();
    }
}

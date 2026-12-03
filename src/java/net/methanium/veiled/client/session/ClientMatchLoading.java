package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.match.MatchClientLoadingPayload;
import net.methanium.veiled.network.payload.match.MatchClientReadyPayload;
import net.methanium.veiled.network.payload.match.MatchPortalLoadingPayload;

/** Client-thread-owned loading handshake, independent of presentation and game permissions. */
public final class ClientMatchLoading {
    private static MatchClientLoadingPayload pending;
    private static MatchPortalLoadingPayload portalPending;
    private ClientMatchLoading() {}
    public static void clear(java.util.UUID matchId) {
        if (pending != null && pending.matchId().equals(matchId)) pending = null;
        if (portalPending != null && portalPending.loading().matchId().equals(matchId)) portalPending = null;
    }
    public static void register() {
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(MatchClientLoadingPayload.TYPE,
            (payload, context) -> {
                pending = payload;
                portalPending = null;
                ClientPortalPolicyState.loading(payload);
            });
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(MatchPortalLoadingPayload.TYPE,
            (payload, context) -> {
                pending = payload.loading();
                portalPending = payload;
                ClientPortalPolicyState.loading(payload.loading());
                ClientPortalPages.prepare(payload);
            });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            pending = null;
            portalPending = null;
            ClientPortalPolicyState.clear();
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var request = pending;
            if (request == null || client.level == null || client.player == null
                    || !client.level.dimension().identifier().toString().equals(request.dimension())) return;
            if ((client.player.blockPosition().getX() >> 4) != request.chunkX()
                    || (client.player.blockPosition().getZ() >> 4) != request.chunkZ()
                    || !client.level.hasChunk(request.chunkX(), request.chunkZ())) return;
            if (!net.methanium.veiled.client.boundary.ClientBoundaryState.readyFor(new net.methanium.veiled.spatial.SpatialContextId(
                    request.contextId()), request.contextSequence(), request.boundaryRevision())) return;
            MatchClientReadyPayload.PortalUsability usability = null;
            var portals = portalPending;
            if (portals != null) {
                ClientPortalPages.prepare(portals);
                if (!ClientPortalPages.prepared(portals)) return;
                usability = new MatchClientReadyPayload.PortalUsability(portals.request(), portals.header().key());
            }
            if (!ClientPlayNetworking.canSend(MatchClientReadyPayload.TYPE)) return;
            try { ClientPlayNetworking.send(new MatchClientReadyPayload(request.matchId(), request.token(), usability)); }
            catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.debug("Could not submit client match readiness", failure);
                return;
            }
            pending = null;
            portalPending = null;
        });
    }
}

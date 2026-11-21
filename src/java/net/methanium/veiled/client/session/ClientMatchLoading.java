package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.match.MatchClientLoadingPayload;
import net.methanium.veiled.network.payload.match.MatchClientReadyPayload;

/** Client-thread-owned loading handshake, independent of presentation and game permissions. */
public final class ClientMatchLoading {
    private static MatchClientLoadingPayload pending;
    private ClientMatchLoading() {}
    public static void clear(java.util.UUID matchId) {
        if (pending != null && pending.matchId().equals(matchId)) pending = null;
    }
    public static void register() {
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(MatchClientLoadingPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                pending = payload;
                ClientPortalPolicyState.matchLoading(payload.matchId(), net.minecraft.resources.Identifier.parse(payload.dimension()));
            }));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            pending = null;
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
            ClientPlayNetworking.send(new MatchClientReadyPayload(request.matchId(), request.token()));
            pending = null;
        });
    }
}

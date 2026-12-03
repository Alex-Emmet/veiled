package net.methanium.veiled.client.atmosphere;

import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload;
import net.minecraft.client.Minecraft;

public final class ClientLanternEmitters {
    private static LanternEmitterPayload current;

    private ClientLanternEmitters() {}

    public static void register() {
        ClientPayloadDispatch.register(LanternEmitterPayload.TYPE, (payload, context) -> {
            // The server can publish the spatial grant before the corresponding match view arrives.
            if (!ClientLanternProxy.currentContext(context.client().level, payload.contextId(),
                    payload.contextSequence(), payload.dimension())) return;
            if (current != null && current.contextId().equals(payload.contextId())
                    && current.contextSequence() == payload.contextSequence()
                    && current.revision() >= payload.revision()) return;
            current = payload;
        });
    }

    static void clear() {
        current = null;
    }

    static LanternEmitterPayload current(Minecraft client) {
        return current != null && matches(client, current) ? current : null;
    }

    private static boolean matches(Minecraft client, LanternEmitterPayload payload) {
        if (client.player == null || !ClientLanternProxy.currentContext(client.level, payload.contextId(),
                payload.contextSequence(), payload.dimension())) return false;

        var playerView = ClientGameState.view();
        if (playerView != null && playerView.selfId().equals(client.player.getUUID())
                && playerView.matchId().equals(payload.matchId())) return true;

        return ClientAudienceState.inObservedMatch() && payload.matchId().equals(ClientAudienceState.matchId());
    }
}

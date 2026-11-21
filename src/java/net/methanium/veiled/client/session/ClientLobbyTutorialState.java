package net.methanium.veiled.client.session;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;

public final class ClientLobbyTutorialState {
    private static LobbyTutorialStatusPayload current;

    private ClientLobbyTutorialState() {}

    public static LobbyTutorialStatusPayload.Status status() {
        return current == null ? LobbyTutorialStatusPayload.Status.UNAVAILABLE : current.status();
    }

    public static void receive(LobbyTutorialStatusPayload next) {
        if (ClientSpatialState.matches(new SpatialContextId(next.contextId()), next.sequence())
                && ClientSpatialState.context().kind() == SpatialContextKind.PUBLIC_LOBBY) current = next;
    }

    public static void request(LobbyTutorialActionPayload.Action action) {
        if (current == null || !ClientPlayNetworking.canSend(LobbyTutorialActionPayload.TYPE)) return;
        ClientPlayNetworking.send(new LobbyTutorialActionPayload(current.contextId(), current.sequence(), action));
    }

    static void clear() { current = null; }
}

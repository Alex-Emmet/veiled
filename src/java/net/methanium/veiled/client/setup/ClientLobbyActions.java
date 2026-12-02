package net.methanium.veiled.client.setup;

import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.session.ClientUiRefresh;
import net.methanium.veiled.client.session.UiDomain;
import net.methanium.veiled.network.payload.setup.room.LobbyActionPayload;
import net.methanium.veiled.network.payload.setup.room.LobbyActionResultPayload;
import net.methanium.veiled.network.view.setup.room.LobbyActionToken;
import net.methanium.veiled.network.view.setup.room.LobbyAdminAction;
import net.minecraft.client.Minecraft;

public final class ClientLobbyActions {
    private record Pending(ClientRoomSession.Token owner, LobbyActionPayload request) {}
    private static Pending pending;
    private static LobbyActionResultPayload.Status feedback;

    private ClientLobbyActions() {}

    public static void register() {
        ClientPayloadDispatch.register(LobbyActionResultPayload.TYPE, (result, context) -> receive(result));
    }

    public static boolean pending() { return pending != null; }
    public static LobbyActionResultPayload.Status feedback() { return feedback; }

    public static void request(LobbyAdminAction action, LobbyActionToken expected) {
        var room = ClientRoomState.view();
        if (room == null || !room.roomEpoch().equals(expected.roomEpoch())
                || room.lobbyStatus().flatMap(status -> status.administration()).isEmpty()
                || pending != null || !ClientPlayNetworking.canSend(LobbyActionPayload.TYPE)) return;
        pending = new Pending(ClientRoomSession.token(), new LobbyActionPayload(UUID.randomUUID(), expected, action));
        feedback = null;
        retry();
    }

    public static void retry() {
        var room = ClientRoomState.view();
        if (pending == null || room == null || !pending.owner().equals(ClientRoomSession.token())
                || !room.roomEpoch().equals(pending.request().expected().roomEpoch())
                || room.lobbyStatus().flatMap(status -> status.administration()).isEmpty()
                || !ClientPlayNetworking.canSend(LobbyActionPayload.TYPE)) return;
        ClientPlayNetworking.send(pending.request());
        refresh();
    }

    private static void receive(LobbyActionResultPayload result) {
        var room = ClientRoomState.view();
        if (room == null || !room.roomEpoch().equals(result.roomEpoch())) return;
        if (result.status() == LobbyActionResultPayload.Status.ACCEPTED) {
            ClientPlayNetworking.send(new LobbyActionResultPayload.Acknowledge(result.operationId(), result.roomEpoch()));
        }
        if (pending == null || !pending.owner().equals(ClientRoomSession.token())
                || !pending.request().operationId().equals(result.operationId())) return;
        pending = null;
        feedback = result.status();
        refresh();
    }

    static void clear() {
        pending = null;
        feedback = null;
    }

    private static void refresh() {
        ClientUiRefresh.request(Minecraft.getInstance(), Set.of(UiDomain.LOBBY_STATUS));
    }
}

package net.methanium.veiled.client.session;

import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload.Action;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload.Status;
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
                && ClientSpatialState.context().kind() == SpatialContextKind.PUBLIC_LOBBY && !next.equals(current)) {
            current = next;
            refresh();
        }
    }

    public static void request(LobbyTutorialActionPayload.Action action) {
        if (current == null || !ClientPlayNetworking.canSend(LobbyTutorialActionPayload.TYPE)) return;
        ClientPlayNetworking.send(new LobbyTutorialActionPayload(current.contextId(), current.sequence(), action));
    }

    public static List<Action> availableActions(Status status) {
        return switch (status) {
            case AVAILABLE, COMPLETED, SKIPPED -> List.of(Action.START);
            case ACTIVE -> List.of(Action.REPLAY, Action.PAUSE, Action.SKIP);
            case RESUMABLE, PAUSED -> List.of(Action.RESUME, Action.SKIP);
            case UNSUPPORTED -> List.of(Action.SKIP);
            case UNAVAILABLE, WRITING, LOADING, STORAGE_UNAVAILABLE, INVALID_CHECKPOINT -> List.of();
        };
    }

    static void clear() {
        if (current == null) return;
        current = null;
        refresh();
    }

    private static void refresh() {
        ClientUiRefresh.request(Minecraft.getInstance(), Set.of(UiDomain.LOBBY_STATUS));
    }
}

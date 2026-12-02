package net.methanium.veiled.client.history;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.network.history.HistoryHead;
import net.methanium.veiled.network.history.HistoryHead.Kind;
import net.methanium.veiled.network.history.HistoryPagePayload;
import net.methanium.veiled.network.history.HistoryRequestPayload;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.minecraft.client.Minecraft;

public final class ClientMatchHistory {
    public enum Status { CURRENT, LOADING, UNAVAILABLE }

    private static final HistoryTransferState transfer = new HistoryTransferState(
        System::nanoTime, ClientMatchHistory::send, ClientMatchHistory::historyUpdated);
    private static ClientRoomSession.Token owner;

    private ClientMatchHistory() {}

    public static void register() {
        ClientPayloadDispatch.register(HistoryPagePayload.TYPE, (payload, context) -> {
            if (ownsTransfer(context.client())) transfer.receive(payload, context.player().registryAccess());
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (transfer.matchId() == null) return;
            if (ownsTransfer(client)) transfer.poll();
            else clear();
        });
    }

    public static void announce(UUID matchId, boolean observing, HistoryHead... heads) {
        var handler = Minecraft.getInstance().getConnection();
        if (handler == null || observing != ClientAudienceState.observing() || ClientUiState.matchEnded(matchId)) return;
        var connection = handler.getConnection();
        var incoming = ClientRoomSession.token(connection);
        if (!ClientRoomSession.owns(incoming, connection)) return;
        if (!incoming.equals(owner)) clear();
        owner = incoming;
        transfer.announce(matchId, observing, heads);
    }

    public static boolean participantStream(UUID matchId) {
        return transfer.owns(matchId, false);
    }

    public static Status status(UUID matchId) {
        return transfer.status(matchId);
    }

    public static PlayerGameView attach(PlayerGameView view) {
        if (!transfer.owns(view.matchId(), false)) return view;
        return view.withHistory(transfer.visible(Kind.KNOWLEDGE), transfer.visible(Kind.PUBLIC_ACTIONS),
            transfer.visible(Kind.PUBLIC_DECLARATIONS));
    }

    public static PublicMatchView attach(PublicMatchView view) {
        if (!transfer.owns(view.matchId(), true)) return view;
        return view.withHistory(transfer.visible(Kind.PUBLIC_ACTIONS), transfer.visible(Kind.PUBLIC_DECLARATIONS));
    }

    public static void observerEnded() {
        if (transfer.observing()) clear();
    }

    public static void clear() {
        owner = null;
        transfer.clear();
    }

    private static boolean ownsTransfer(Minecraft client) {
        var matchId = transfer.matchId();
        var handler = client.getConnection();
        if (matchId == null || handler == null || !ClientRoomSession.owns(owner, handler.getConnection())
                || ClientUiState.matchEnded(matchId) || transfer.observing() != ClientAudienceState.observing()) return false;

        if (transfer.observing()) return matchId.equals(ClientAudienceState.matchId());
        var participant = ClientGameState.view();
        return participant != null && matchId.equals(participant.matchId());
    }

    private static void send(HistoryRequestPayload request) {
        if (!ClientPlayNetworking.canSend(HistoryRequestPayload.TYPE)) {
            throw new IllegalStateException("History channel is unavailable");
        }
        ClientPlayNetworking.send(request);
    }

    private static void historyUpdated(Map<Kind, List<?>> initial) {
        if (transfer.observing()) {
            ClientAudienceState.historyUpdated();
        } else {
            var current = ClientGameState.view();
            PlayerGameView baseline = null;
            if (!initial.isEmpty() && current != null) {
                baseline = current.withHistory(HistoryTransferState.values(initial, Kind.KNOWLEDGE),
                    HistoryTransferState.values(initial, Kind.PUBLIC_ACTIONS),
                    HistoryTransferState.values(initial, Kind.PUBLIC_DECLARATIONS));
            }
            ClientGameState.historyUpdated(baseline);
        }
    }
}

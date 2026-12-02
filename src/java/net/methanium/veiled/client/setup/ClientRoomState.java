package net.methanium.veiled.client.setup;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.*;

import net.methanium.veiled.network.view.setup.room.RoomView;
import net.methanium.veiled.network.view.setup.room.ReadyState;
import net.methanium.veiled.network.view.setup.room.LobbyPresence;
import net.methanium.veiled.network.payload.setup.room.RoomRosterPayload;
import net.methanium.veiled.network.view.setup.room.RoomPlayerView;

public final class ClientRoomState {
    private static volatile RoomView view;
    private static volatile long generation;
    private static net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload pendingReady;
    private static net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload readyFeedback;
    private static String readyContextChange;
    private ClientRoomState() {}
    public static RoomView view() { return view; }
    public static long generation() { return generation; }
    public static long rosterUpdates() { return ClientRoomRoster.updates(); }
    public static java.util.List<RoomPlayerView> rosterRows(int offset, int limit) {
        return ClientRoomRoster.rows(view, offset, limit);
    }
    public static void receiveRoster(RoomRosterPayload.Page page) { ClientRoomRoster.receive(view, page); }
    public static boolean update(RoomView incoming) {
        return update(incoming, null);
    }
    public static boolean update(RoomView incoming, java.util.UUID viewer) {
        if (view != null && (!view.roomEpoch().equals(incoming.roomEpoch()) || incoming.roomRevision() <= view.roomRevision())) return false;
        boolean codeChanged = view == null ? incoming.joinCode() != null : !java.util.Objects.equals(view.joinCode(), incoming.joinCode());
        if (viewer != null) {
            var before = view == null ? null : view.player(viewer);
            var after = incoming.player(viewer);
            if (after == null || !after.included()) readyContextChange = null;
            else if (view != null && view.roomEpoch().equals(incoming.roomEpoch()) && before != null
                    && before.readiness() == ReadyState.READY && after.readiness() != ReadyState.READY) {
                var oldToken = view.readyToken(); var newToken = incoming.readyToken();
                if (oldToken.selectionRevision() != newToken.selectionRevision()) readyContextChange = "screen.veiled.room.readiness.map_changed";
                else if (oldToken.publicRulesRevision() != newToken.publicRulesRevision()) readyContextChange = "screen.veiled.room.readiness.rules_changed";
                else if (oldToken.rosterRevision() != newToken.rosterRevision()) readyContextChange = "screen.veiled.room.readiness.roster_changed";
            }
        }
        boolean lobbyChanged = view == null ? incoming.lobbyStatus().isPresent()
            : !incoming.lobbyStatus().equals(view.lobbyStatus())
                || incoming.lobbyStatus().isPresent() && (incoming.surface() != view.surface()
                    || incoming.stage() != view.stage() || !incoming.capabilities().equals(view.capabilities())
                    || presence(view, viewer) != presence(incoming, viewer));
        if (view == null || view.roster().revision() != incoming.roster().revision()) ClientRoomRoster.clear();
        view = incoming;
        if (lobbyChanged)
            ClientUiRefresh.request(net.minecraft.client.Minecraft.getInstance(), java.util.Set.of(UiDomain.LOBBY_STATUS));
        ClientAudienceState.roomUpdated();
        if (codeChanged) {
            net.methanium.veiled.client.screen.book.workspace.ClientLetterInbox.referencesChanged();
            ClientUiRefresh.request(net.minecraft.client.Minecraft.getInstance(), java.util.Set.of(UiDomain.LETTERS));
        }
        if (pendingReady != null && !pendingReady.token().equals(incoming.readyToken())) pendingReady = null;
        if (readyFeedback != null && !readyFeedback.current().equals(incoming.readyToken())) readyFeedback = null;
        ClientBookReferenceState.authorize(incoming);
        if (net.methanium.veiled.client.screen.book.workspace.ClientLetterInbox.authorizationChanged())
            ClientUiRefresh.request(net.minecraft.client.Minecraft.getInstance(), java.util.Set.of(UiDomain.LETTERS));
        if (incoming.surface() != net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT)
            net.methanium.veiled.client.screen.diagram.ClientDiagramModels.clear();
        if (incoming.surface() != net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                || ClientShopState.view() != null && !java.util.Objects.equals(incoming.matchId(), ClientShopState.view().matchId())) ClientShopState.clear();
        if (!incoming.capabilities().editSetup()) {
            ClientSetupSnapshotState.clear();
            ClientSetupRecovery.clear();
            ClientSetupDelivery.clear();
            ClientSetupOperations.clear();
            net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel.clear();
        }
        return true;
    }
    public static String readyContextChange() { return readyContextChange; }
    public static boolean readyPending() { return pendingReady!=null; }
    public static net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload readyFeedback() { return readyFeedback; }
    public static void setReady(boolean ready) {
        if (view==null) return;
        var player = net.minecraft.client.Minecraft.getInstance().player;
        var own = player == null ? null : view.player(player.getUUID());
        if (own == null || !own.maySetReady()) return;
        var request = pendingReady == null
            ? new net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload(view.readyToken(), ready)
            : pendingReady;
        var submission = net.methanium.veiled.client.network.ClientParticipantRequests.sendReady(request);
        if (submission.submitted()) pendingReady = request;
    }
    public static void readyUnresolved(java.util.UUID operationId) {
        if (pendingReady == null || !pendingReady.operationId().equals(operationId)) return;
        net.methanium.veiled.client.hud.ClientUiState.showPopup(
            net.minecraft.network.chat.Component.translatable("screen.veiled.room.ready_result.unresolved"), 100);
    }

    public static void readyResult(net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload result) {
        if (view==null || pendingReady==null || !view.roomEpoch().equals(result.current().roomEpoch()) || !pendingReady.operationId().equals(result.operationId())) return;
        pendingReady=null;
        if (result.status() == net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.ACCEPTED) readyContextChange = null;
        readyFeedback = result.status() == net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.ACCEPTED ? null : result;
        if (result.status()!=net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.ACCEPTED)
            net.methanium.veiled.client.hud.ClientUiState.showPopup(net.minecraft.network.chat.Component.translatable(
                "screen.veiled.room.ready_result."+result.status().name().toLowerCase(java.util.Locale.ROOT)),100);
    }
    private static LobbyPresence presence(RoomView room, java.util.UUID viewer) {
        var own = viewer == null ? null : room.player(viewer);
        return own == null ? null : own.presence();
    }

    public static void clear() {
        view = null;
        ClientRoomRoster.clear();
        pendingReady = null;
        readyFeedback = null;
        readyContextChange = null;
        ClientLobbyActions.clear();
        generation++;
    }
}

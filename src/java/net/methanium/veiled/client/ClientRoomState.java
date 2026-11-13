package net.methanium.veiled.client;

import net.methanium.veiled.network.view.RoomView;

public final class ClientRoomState {
    private static volatile RoomView view;
    private static volatile long generation;
    private static net.methanium.veiled.network.payload.setup.SetRoomReadyPayload pendingReady;
    private ClientRoomState() {}
    public static RoomView view() { return view; }
    public static long generation() { return generation; }
    public static boolean update(RoomView incoming) {
        if (view != null && (!view.roomEpoch().equals(incoming.roomEpoch()) || incoming.roomRevision() <= view.roomRevision())) return false;
        view = incoming;
        if (pendingReady != null && !pendingReady.token().equals(incoming.readyToken())) pendingReady = null;
        ClientBookReferenceState.authorize(incoming);
        if (net.methanium.veiled.client.screen.ClientLetterInbox.authorizationChanged())
            ClientUiRefresh.request(net.minecraft.client.Minecraft.getInstance(), java.util.Set.of(UiDomain.LETTERS));
        if (incoming.surface() != net.methanium.veiled.network.view.PlayerSurface.ACTIVE_PARTICIPANT)
            net.methanium.veiled.client.screen.ClientDiagramModels.clear();
        if (incoming.surface() != net.methanium.veiled.network.view.PlayerSurface.ACTIVE_PARTICIPANT
                || ClientShopState.view() != null && !java.util.Objects.equals(incoming.matchId(), ClientShopState.view().matchId())) ClientShopState.clear();
        if (!incoming.capabilities().editSetup()) {
            ClientSetupSnapshotState.clear();
            ClientSetupRecovery.clear();
            ClientSetupOperations.clear();
            ClientMatchSetupState.clear();
            ClientRosterSetupState.clear();
            ClientGameSettingsState.clear();
            net.methanium.veiled.client.screen.SetupDashboardModel.clear();
        }
        return true;
    }
    public static boolean readyPending() { return pendingReady!=null; }
    public static void setReady(boolean ready) {
        if (view==null) return;
        if (pendingReady==null) pendingReady=new net.methanium.veiled.network.payload.setup.SetRoomReadyPayload(view.readyToken(),ready);
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(pendingReady);
    }
    public static void readyResult(net.methanium.veiled.network.payload.setup.RoomReadyResultPayload result) {
        if (view==null || pendingReady==null || !view.roomEpoch().equals(result.current().roomEpoch()) || !pendingReady.operationId().equals(result.operationId())) return;
        pendingReady=null;
        if (result.status()!=net.methanium.veiled.network.payload.setup.RoomReadyResultPayload.Status.ACCEPTED)
            net.methanium.veiled.client.hud.ClientUiState.showPopup(net.minecraft.network.chat.Component.translatable(
                "screen.veiled.room.ready_result."+result.status().name().toLowerCase(java.util.Locale.ROOT)),100);
    }
    public static void clear() { view = null; pendingReady=null; generation++; }
}

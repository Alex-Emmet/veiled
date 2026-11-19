package net.methanium.veiled.client.hosting;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.methanium.veiled.network.view.setup.room.WaitingMode;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;

public final class ClientHostedMapSelection {
    private static SelectHostedMapPayload submitted;
    private static SetupApplyResultPayload result;
    private static boolean awaitingResult;
    private static long acknowledgedRevision = -1;
    private static ClientRoomSession.Token owner;
    private static Connection source;
    private static UUID epoch;

    private ClientHostedMapSelection() {}

    private static boolean ownsContext() {
        var room = ClientRoomState.view();
        var client = Minecraft.getInstance();
        return room != null && room.mode() == WaitingMode.PRIVATE_ROOM && room.stage() == RoomStage.WAITING
            && room.capabilities().editSetup() && room.roomEpoch().equals(epoch)
            && client.player != null && client.player.connection.getConnection() == source
            && ClientRoomSession.owns(owner, source);
    }

    public static void reconcile() {
        if (submitted != null && !ownsContext()) clear();
    }

    public static SelectHostedMapPayload submitted() { reconcile(); return submitted; }
    public static SetupApplyResultPayload result() { reconcile(); return result; }
    public static boolean awaitingResult() { reconcile(); return awaitingResult; }
    public static boolean busy() {
        reconcile();
        if (awaitingResult) return true;
        if (acknowledgedRevision < 0) return false;
        var room = ClientRoomState.view();
        boolean synchronizing = room == null || room.configRevision() < acknowledgedRevision
            || !ClientSetupSnapshotState.revisionsCurrent()
            || ClientSetupSnapshotState.current().configRevision() < acknowledgedRevision;
        if (!synchronizing) acknowledgedRevision = -1;
        return synchronizing;
    }

    public static boolean submit(SelectHostedMapPayload request, net.methanium.veiled.hosting.catalogue.release.MapRelease release) {
        reconcile();
        var room = ClientRoomState.view();
        var model = SetupDashboardModel.get();
        if (release == null || !release.releaseId().equals(request.releaseId()) || !release.selection().equals(request.selection())
                || !Minecraft.getInstance().allowsMultiplayer()
                || !release.compatibility().canLoadOn(HostCompatibility.current(release.compatibility().requiredStemIds()))
                || busy() || model.dirty() || model.busy() || !ClientSetupSnapshotState.revisionsCurrent()
                || room == null || !request.roomEpoch().equals(room.roomEpoch())
                || request.expectedConfigRevision() != room.configRevision()
                || request.expectedSelectionRevision() != room.selectionRevision()) return false;
        var client = Minecraft.getInstance();
        if (client.player == null) return false;
        source = client.player.connection.getConnection();
        owner = ClientRoomSession.token(source);
        epoch = request.roomEpoch();
        if (!ownsContext()) { clear(); return false; }
        submitted = request;
        result = null;
        acknowledgedRevision = -1;
        awaitingResult = true;
        ClientPlayNetworking.send(request);
        return true;
    }

    public static void retry() {
        if (awaitingResult() && ownsContext()) ClientPlayNetworking.send(submitted);
    }

    public static void receive(SetupApplyResultPayload incoming) {
        reconcile();
        if (!awaitingResult || submitted == null || !ownsContext()
                || !epoch.equals(incoming.roomEpoch()) || !submitted.operationId().equals(incoming.operationId())) return;
        result = incoming;
        awaitingResult = false;
        acknowledgedRevision = incoming.status() == SetupApplyResultPayload.Status.APPLIED ? incoming.configRevision() : -1;
    }

    public static void clear() {
        submitted = null; result = null; awaitingResult = false; acknowledgedRevision = -1;
        owner = null; source = null; epoch = null;
    }
}

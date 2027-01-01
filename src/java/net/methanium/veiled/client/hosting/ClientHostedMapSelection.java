package net.methanium.veiled.client.hosting;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ClientSetupRecovery;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload;
import net.methanium.veiled.network.payload.setup.map.SelectionStamp;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.methanium.veiled.network.view.setup.room.WaitingMode;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class ClientHostedMapSelection {
    private enum Phase { UNDISCOVERED, DISCOVERING, READY, SELECTING, REFRESHING, WAITING_FOR_SETUP }

    record Intent(String releaseId, InstalledMapSelection selection, boolean clearOverrides,
            long expectedSelectionRevision, long expectedConfigRevision, UUID operationId) {}

    private static final long INITIAL_RETRY_NANOS = 250_000_000L;
    private static final long MAX_RETRY_NANOS = 4_000_000_000L;
    private static final ClientHostedMapSelection INSTANCE = new ClientHostedMapSelection(ClientPlayNetworking::send, System::nanoTime);

    private final Consumer<CustomPacketPayload> send;
    private final LongSupplier clock;
    private Phase phase = Phase.UNDISCOVERED;
    private ClientRoomSession.Token owner;
    private Connection source;
    private UUID roomEpoch;
    private UUID scope;
    private long ledgerEpoch;
    private Intent intent;
    private CustomPacketPayload outstanding;
    private SetupApplyResultPayload result;
    private String diagnostic = "";
    private long retryAt, retryDelay;

    ClientHostedMapSelection(Consumer<CustomPacketPayload> send, LongSupplier clock) {
        this.send = send;
        this.clock = clock;
    }

    public static ClientHostedMapSelection get() { return INSTANCE; }

    private boolean ownsContext() {
        var room = ClientRoomState.view();
        var client = Minecraft.getInstance();
        return room != null && room.mode() == WaitingMode.PRIVATE_ROOM && room.stage() == RoomStage.WAITING
            && room.capabilities().editSetup() && room.roomEpoch().equals(roomEpoch) && client.allowsMultiplayer()
            && client.player != null && client.player.connection.getConnection() == source
            && ClientRoomSession.owns(owner, source);
    }

    public void reconcile() {
        if (owner != null && !ownsContext()) {
            clear();
        } else if (phase == Phase.WAITING_FOR_SETUP && ClientSetupSnapshotState.revisionsCurrent()
                && ClientSetupSnapshotState.current().configRevision() >= result.configRevision()) {
            phase = Phase.READY;
        }
    }

    Intent intent() { reconcile(); return intent; }

    public InstalledMapSelection intendedSelection() {
        reconcile();
        return intent == null ? null : intent.selection();
    }

    public SetupApplyResultPayload result() { reconcile(); return result; }
    public String diagnostic() { reconcile(); return diagnostic; }

    public boolean awaitingResult() {
        reconcile();
        return outstanding != null;
    }

    public boolean busy() {
        reconcile();
        return outstanding != null || phase == Phase.WAITING_FOR_SETUP;
    }

    public boolean submit(MapRelease release, boolean clearOverrides) {
        var room = ClientRoomState.view();
        var client = Minecraft.getInstance();
        var model = SetupDashboardModel.get();
        if (release == null || !client.allowsMultiplayer()
                || !release.compatibility().canLoadOn(HostCompatibility.current(release.compatibility().requiredStemIds()))
                || busy() || model.saving() || model.busy() || !ClientSetupSnapshotState.revisionsCurrent()
                || room == null || client.player == null) return false;

        source = client.player.connection.getConnection();
        owner = ClientRoomSession.token(source);
        roomEpoch = room.roomEpoch();
        if (!ownsContext()) {
            clear();
            return false;
        }

        intent = new Intent(release.releaseId(), release.selection(), clearOverrides,
            room.selectionRevision(), room.configRevision(), UUID.randomUUID());
        result = null;
        diagnostic = "";
        if (phase == Phase.READY) sendSelection();
        else begin(Phase.DISCOVERING, new SelectionLedgerPayload.Discover(roomEpoch, UUID.randomUUID()));
        return true;
    }

    public void retry() {
        reconcile();
        if (outstanding != null && clock.getAsLong() - retryAt >= 0) sendOutstanding();
    }

    public void receive(SelectionLedgerPayload.Discovered reply) {
        reconcile();
        if (phase != Phase.DISCOVERING || !reply.request().equals(outstanding)) return;
        scope = reply.scope();
        ledgerEpoch = reply.epoch();
        sendSelection();
    }

    public void receive(SelectHostedMapPayload.Result reply) {
        reconcile();
        if (phase != Phase.SELECTING || !(outstanding instanceof SelectHostedMapPayload command)
                || !command.roomEpoch().equals(reply.roomEpoch()) || !command.stamp().equals(reply.stamp())) return;

        switch (reply.kind()) {
            case TERMINAL -> {
                outstanding = null;
                result = reply.terminal();
                diagnostic = "";
                phase = result.status() == SetupApplyResultPayload.Status.APPLIED ? Phase.WAITING_FOR_SETUP : Phase.READY;
            }
            case IN_PROGRESS, RETRY_LATER -> diagnostic = reply.diagnostic();
            case REFRESH_REQUIRED -> begin(Phase.REFRESHING,
                new SelectionLedgerPayload.Refresh(roomEpoch, scope, ledgerEpoch, UUID.randomUUID()));
            case STALE_SCOPE -> recoverRoom();
            case OPERATION_REUSED -> stop(Phase.READY, reply.diagnostic());
        }
    }

    public void receive(SelectionLedgerPayload.RefreshResult reply) {
        reconcile();
        if (phase != Phase.REFRESHING || !reply.request().equals(outstanding)) return;

        switch (reply.status()) {
            case REFRESHED -> {
                ledgerEpoch = reply.currentEpoch();
                sendSelection();
            }
            case BUSY -> diagnostic = "error.veiled.setup.saving";
            case STALE_SCOPE, STALE_EPOCH -> recoverRoom();
            case OPERATION_REUSED -> stop(Phase.READY, "error.veiled.setup.operation_reused");
            case EXHAUSTED -> stop(Phase.READY, "error.veiled.setup.operation_history_exhausted");
        }
    }

    private void sendSelection() {
        begin(Phase.SELECTING, new SelectHostedMapPayload(roomEpoch, new SelectionStamp(scope, ledgerEpoch, intent.operationId()),
            intent.expectedSelectionRevision(), intent.expectedConfigRevision(), intent.releaseId(), intent.selection(), intent.clearOverrides()));
    }

    private void begin(Phase next, CustomPacketPayload packet) {
        phase = next;
        outstanding = packet;
        diagnostic = "";
        retryDelay = INITIAL_RETRY_NANOS;
        sendOutstanding();
    }

    private void sendOutstanding() {
        if (!ownsContext()) {
            clear();
            return;
        }

        retryAt = clock.getAsLong() + retryDelay;
        retryDelay = Math.min(retryDelay * 2, MAX_RETRY_NANOS);
        try {
            send.accept(outstanding);
        } catch (RuntimeException delivery) {
            Veiled.LOGGER.debug("Map selection request delivery will retry", delivery);
        }
    }

    private void recoverRoom() {
        stop(Phase.UNDISCOVERED, "error.veiled.setup.unavailable");
        scope = null;
        ClientSetupSnapshotState.clear();
        ClientSetupRecovery.retry();
    }

    private void stop(Phase next, String diagnostic) {
        phase = next;
        outstanding = null;
        intent = null;
        this.diagnostic = diagnostic;
    }

    public void clear() {
        stop(Phase.UNDISCOVERED, "");
        owner = null;
        source = null;
        roomEpoch = null;
        scope = null;
        result = null;
    }
}

package net.methanium.veiled.client.setup;

import java.util.Objects;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.network.payload.setup.snapshot.RequestMatchSetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotFailurePayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class ClientSetupRecovery {
    private static ClientRoomSession.Token owner;
    private static UUID epoch, pending;
    private static final net.methanium.veiled.client.request.ReadRetryGate gate = new net.methanium.veiled.client.request.ReadRetryGate(net.methanium.veiled.client.request.ReadRecoveryTiming.DEFAULT.retryInterval(), net.methanium.veiled.client.request.ReadRecoveryTiming.DEFAULT.setupSnapshotDeadline());
    private static long attempt;
    private static int staleTicks;
    private static Component error;
    private static long revision;
    private ClientSetupRecovery() {}
    public static Component error() { return error; }
    public static long revision() { return revision; }
    public static void tick(Minecraft client) {
        if (!connected(client)) { clear(); return; }
        var room = ClientRoomState.view();
        if (room == null || !room.capabilities().editSetup()) { clear(); return; }
        if (!Objects.equals(owner, ClientRoomSession.token()) || !Objects.equals(epoch, room.roomEpoch())) {
            clear(); owner = ClientRoomSession.token(); epoch = room.roomEpoch();
        }
        if (ClientSetupSnapshotState.revisionsCurrent() && !ClientSetupDelivery.awaitingContent()) {
            if (pending != null || error != null || gate.enabled()) { pending = null; error = null; gate.stop(); revision++; }
            staleTicks = 0;
            return;
        }
        if (!gate.enabled() && (ClientSetupDelivery.awaitingContent() || ClientSetupSnapshotState.available() == null || ++staleTicks >= 20)) gate.restart();
        if (pending != null && gate.expired(attempt)) {
            timedOut();
        }
        if (gate.due()) request();
    }
    private static void request() {
        if (!connected(Minecraft.getInstance()) || !gate.due()) return;
        var room = ClientRoomState.view();
        if (room == null || !room.capabilities().editSetup()) return;
        attempt = gate.begin();
        pending = UUID.randomUUID(); revision++;
        try {
            ClientPlayNetworking.send(new RequestMatchSetupPayload(pending));
            net.methanium.veiled.client.diagnostics.ClientUiOpening.requestSent("setup");
        } catch (RuntimeException failure) {
            timedOut();
        }
    }
    private static void timedOut() {
        pending = null;
        error = Component.translatable("error.veiled.setup.timeout");
        gate.retry(attempt);
        revision++;
    }
    private static boolean connected(Minecraft client) {
        var connection = client.getConnection();
        return client.level != null && connection != null
            && ClientRoomSession.owns(ClientRoomSession.token(), connection.getConnection());
    }
    public static void retry() { if (pending == null && !gate.enabled()) gate.restart(); }
    public static void accepted(SetupSnapshotPayload payload) {
        if (!Objects.equals(epoch, payload.roomEpoch()) || !Objects.equals(owner, ClientRoomSession.token())) return;
        boolean replied = payload.requestId().equals(pending);
        boolean current = ClientSetupSnapshotState.revisionsCurrent();
        if (replied && current) ClientSetupDelivery.clear();
        boolean recovered = current && !ClientSetupDelivery.awaitingContent();
        if (replied || recovered) {
            pending = null;
            if (recovered) { error = null; gate.stop(); staleTicks = 0; }
            else gate.retry(attempt);
            revision++;
            net.methanium.veiled.client.diagnostics.ClientUiOpening.accepted("setup");
        }
    }
    public static void failed(SetupSnapshotFailurePayload payload) {
        if (!Objects.equals(owner, ClientRoomSession.token()) || !Objects.equals(pending, payload.requestId())) return;
        pending = null; error = Component.translatable(payload.errorKey()); gate.retry(attempt); revision++;
    }
    public static void clear() {
        if (owner == null && epoch == null && pending == null && error == null && !gate.enabled()) return;
        owner = null; epoch = null; pending = null; error = null; gate.stop(); staleTicks = 0; revision++;
    }
}

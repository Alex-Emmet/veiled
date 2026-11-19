package net.methanium.veiled.client.setup;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.*;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class ClientSetupRecovery {
    private static ClientRoomSession.Token owner;
    private static UUID epoch, pending;
    private static int waitTicks, attempts, staleTicks;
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
        if (ClientSetupSnapshotState.revisionsCurrent()) {
            if (pending != null || error != null) { pending = null; error = null; attempts = 0; revision++; }
            staleTicks = 0;
            return;
        }
        if (pending != null) {
            if (++waitTicks >= 100) {
                pending = null;
                if (attempts >= 3) error = Component.translatable("error.veiled.setup.timeout");
                revision++;
            }
        } else if (error == null && !ClientSetupSnapshotState.revisionsCurrent()
                && (ClientSetupSnapshotState.available() == null || ++staleTicks >= 20)) request();
    }
    private static void request() {
        if (!connected(Minecraft.getInstance())) return;
        var room = ClientRoomState.view();
        if (room == null || !room.capabilities().editSetup()) return;
        owner = ClientRoomSession.token(); epoch = room.roomEpoch();
        pending = UUID.randomUUID(); waitTicks = 0; attempts++; revision++;
        ClientPlayNetworking.send(new RequestMatchSetupPayload(pending));
        net.methanium.veiled.client.diagnostics.ClientUiOpening.requestSent("setup");
    }
    private static boolean connected(Minecraft client) {
        var connection = client.getConnection();
        return client.level != null && connection != null
            && ClientRoomSession.owns(ClientRoomSession.token(), connection.getConnection());
    }
    public static void retry() { if (pending == null) { attempts = 0; error = null; request(); } }
    public static void accepted(SetupSnapshotPayload payload) {
        if (!Objects.equals(epoch, payload.roomEpoch()) || !Objects.equals(owner, ClientRoomSession.token())) return;
        if (payload.requestId().equals(pending) || ClientSetupSnapshotState.revisionsCurrent()) {
            pending = null; error = null; attempts = 0; staleTicks = 0; revision++;
            net.methanium.veiled.client.diagnostics.ClientUiOpening.accepted("setup");
        }
    }
    public static void failed(SetupSnapshotFailurePayload payload) {
        if (!Objects.equals(owner, ClientRoomSession.token()) || !Objects.equals(pending, payload.requestId())) return;
        pending = null; error = Component.translatable(payload.errorKey()); revision++;
    }
    public static void clear() {
        if (owner == null && epoch == null && pending == null && error == null) return;
        owner = null; epoch = null; pending = null; error = null; waitTicks = 0; attempts = 0; staleTicks = 0; revision++;
    }
}

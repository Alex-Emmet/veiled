package net.methanium.veiled.client.setup;

import net.methanium.veiled.client.*;

import java.util.*;
import java.util.function.Consumer;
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
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class ClientSetupOperations {
    private static ApplySetupPayload pending;
    private static Consumer<SetupApplyResultPayload> completion;
    private static long acknowledgedRevision = -1;
    private ClientSetupOperations() {}

    public static boolean pending() {
        var snapshot = ClientSetupSnapshotState.current();
        return pending != null || acknowledgedRevision >= 0 && (snapshot == null || snapshot.configRevision() < acknowledgedRevision);
    }
    public enum Phase {
        IDLE, WAITING_FOR_ACKNOWLEDGEMENT, WAITING_FOR_SNAPSHOT
    }

    public static Phase phase() {
        if (pending != null) return Phase.WAITING_FOR_ACKNOWLEDGEMENT;
        return pending() ? Phase.WAITING_FOR_SNAPSHOT : Phase.IDLE;
    }

    public static boolean awaitingAcknowledgment() { return phase() == Phase.WAITING_FOR_ACKNOWLEDGEMENT; }
    public static boolean apply(SetupPatch patch, Consumer<SetupApplyResultPayload> callback) {
        var snapshot = ClientSetupSnapshotState.current();
        return apply(patch, snapshot, snapshot == null ? 0 : snapshot.configRevision(), callback);
    }

    public static boolean apply(SetupPatch patch, SetupSnapshotPayload snapshot, long configRevision,
            Consumer<SetupApplyResultPayload> callback) {
        var room = ClientRoomState.view();
        if (pending() || snapshot == null || room == null || !room.capabilities().editSetup()) {
            net.methanium.veiled.client.hud.ClientUiState.showPopup(
                net.minecraft.network.chat.Component.translatable("screen.veiled.setup.operation_pending"), 80);
            return false;
        }
        pending = new ApplySetupPayload(snapshot.roomEpoch(), UUID.randomUUID(), configRevision,
            snapshot.editorContextRevision(), snapshot.rosterRevision(), patch);
        completion = callback;
        ClientPlayNetworking.send(pending);
        return true;
    }
    public static void retry() {
        var room = ClientRoomState.view();
        if (pending != null && room != null && room.capabilities().editSetup() && room.roomEpoch().equals(pending.roomEpoch())) ClientPlayNetworking.send(pending);
    }
    public static void receive(SetupApplyResultPayload result) {
        if (pending == null || !pending.roomEpoch().equals(result.roomEpoch()) || !pending.operationId().equals(result.operationId())) return;
        var callback = completion;
        pending = null; completion = null;
        if (result.status() == SetupApplyResultPayload.Status.APPLIED) acknowledgedRevision = result.configRevision();
        if (callback != null) callback.accept(result);
        net.methanium.veiled.client.session.ClientUiRefresh.request(net.minecraft.client.Minecraft.getInstance(),
            java.util.Set.of(net.methanium.veiled.client.session.UiDomain.SETUP));
        if (!result.errorKey().isEmpty()) net.methanium.veiled.client.hud.ClientUiState.showPopup(
            net.minecraft.network.chat.Component.translatable(result.errorKey(),result.errorArguments().toArray()), 100);
    }
    public static void clear() { pending = null; completion = null; acknowledgedRevision = -1; }

    public static void send(CustomPacketPayload payload) {
        SetupPatch patch = switch (payload) {
            case SelectMatchMapPayload p -> new SetupPatch(new SetupPatch.MapSelection(p.mapId(), p.clearOverrides()), null, null, null, null, List.of(), false, List.of());
            case ApplyMatchPresetPayload p -> new SetupPatch(null, p.presetId(), null, null, null, List.of(), false, List.of());
            case ApplyRosterPresetPayload p -> new SetupPatch(null, null, p.presetId(), null, null, List.of(), false, List.of());
            case SetRosterCountsPayload p -> new SetupPatch(null, null, null, new net.methanium.veiled.game.content.role.roster.model.RosterCounts(
                p.villagers(), p.burdeners(), p.accomplices(), p.instigators(), p.neutrals()), null, List.of(), false, List.of());
            case SetRoleEnabledPayload p -> new SetupPatch(null, null, null, null, null, List.of(new SetupPatch.RoleChange(p.roleId(), p.enabled())), false, List.of());
            case RolePoolOperationPayload p -> new SetupPatch(null, null, null, null, p.operation(), List.of(), false, List.of());
            case ApplyGameSettingOverridesPayload p -> SetupPatch.settings(p.changes());
            default -> throw new IllegalArgumentException("Not a setup mutation");
        };
        net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel.get().stage(patch);
    }
}

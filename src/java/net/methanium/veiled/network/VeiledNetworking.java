package net.methanium.veiled.network;

import net.methanium.veiled.network.asset.AssetReceipt;
import net.methanium.veiled.network.atmosphere.ShaderAtmospherePayload;
import net.methanium.veiled.server.runtime.*;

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


import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.payload.gameplay.feedback.ActionResultPayload;
import net.methanium.veiled.game.session.error.GameRuleException;

public final class VeiledNetworking {
    private VeiledNetworking() {}

    public static void registerPayloadTypes() {
        AssetReceipt.registerTypes();
        ShaderAtmospherePayload.register();
        net.methanium.veiled.server.presentation.PublishedOpticalHints.register();
        net.methanium.veiled.network.compatibility.ReleaseCompatibility.registerTypes();
        net.methanium.veiled.network.receiver.observer.ObserverNetworking.registerTypes();
        net.methanium.veiled.network.recap.RecapNetworking.registerTypes();
        SpatialNetworking.registerTypes();
        net.methanium.veiled.network.boundary.BoundaryNetworking.registerTypes();
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.spatial.VoiceMixPayload.TYPE, net.methanium.veiled.network.payload.spatial.VoiceMixPayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.CODEC);
        SetupNetworking.registerTypes();
        PublishedCartographyNetworking.registerTypes();
        CartographyNetworking.registerTypes();
        ShopNetworking.registerTypes();
        DocumentNetworking.registerTypes();
        InventoryNetworking.registerTypes();
        PlacedItemNetworking.registerTypes();
        PhotographyNetworking.registerTypes();
        GameplayNetworking.registerTypes();
        net.methanium.veiled.network.history.HistoryNetworking.registerTypes();
        MapEditorNetworking.registerTypes();
    }

    public static void registerServerReceivers() {
        AssetReceipt.registerServer();
        net.methanium.veiled.network.compatibility.ReleaseCompatibility.registerServer();
        net.methanium.veiled.network.receiver.observer.ObserverNetworking.registerServer();
        net.methanium.veiled.network.recap.RecapNetworking.registerServer();
        SpatialNetworking.registerServer();
        net.methanium.veiled.network.boundary.BoundaryNetworking.registerServer();
        SetupNetworking.registerServer();
        PublishedCartographyNetworking.registerServer();
        CartographyNetworking.registerServer();
        ShopNetworking.registerServer();
        DocumentNetworking.registerServer();
        InventoryNetworking.registerServer();
        PlacedItemNetworking.registerServer();
        PhotographyNetworking.registerServer();
        GameplayNetworking.registerServer();
        net.methanium.veiled.network.history.HistoryNetworking.registerServer();
        MapEditorNetworking.registerServer();
    }

    public static void sendFailure(net.minecraft.server.level.ServerPlayer player,
            String action, Throwable failure) {
        String key = switch (action) {
            case "start_match" -> "error.veiled.operation.start_match";
            case "nominate" -> "error.veiled.operation.nominate";
            case "toggle_hand" -> "error.veiled.operation.toggle_hand";
            case "select_ability", "clear_ability_decision", "pass_ability", "answer_prompt" -> "error.veiled.operation.night_decision";
            default -> "error.veiled.operation.action";
        };
        sendFailure(player, action, new net.methanium.veiled.server.diagnostic.OperationContext(key,
            key.equals("error.veiled.operation.action") ? java.util.List.of(action) : java.util.List.of()), failure);
    }

    public static void sendFailure(net.minecraft.server.level.ServerPlayer player, String action,
            net.methanium.veiled.server.diagnostic.OperationContext operation, Throwable failure) {
        var projected = ActionFailureProjector.project(failure);
        if (!projected.clientSafe() || failure.getSuppressed().length > 0
                || net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure).getSuppressed().length > 0) {
            Veiled.LOGGER.error("Veiled action {} failed for {}", action, player.getUUID(), failure);
        }
        var payload = new ActionResultPayload(action, false, operation.translationKey(),
            operation.arguments(), projected.messageKey(), projected.arguments(), projected.details().stream()
                .map(net.methanium.veiled.network.payload.gameplay.feedback.DiagnosticIssuePayload::from).toList());
        if (payload.details().stream().anyMatch(issue -> issue.translationKey().equals("error.veiled.diagnostics.truncated"))) {
            Veiled.LOGGER.warn("Complete validation report for action {} by {}: {}", action, player.getUUID(), projected.details());
        }
        ServerPlayNetworking.send(player, payload);
    }

    public static void sendFailure(net.minecraft.server.level.ServerPlayer player, String action, String reason) {
        sendFailure(player, action, new GameRuleException(reason));
    }
}

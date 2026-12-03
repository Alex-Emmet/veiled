package net.methanium.veiled.network.receiver.mapeditor;

import net.methanium.veiled.network.payload.cartography.AuthoredPathWindowProtocol;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol;
import net.methanium.veiled.network.payload.cartography.PathPreviewProtocol;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.cartography.editing.EditorOperationHistory;
import net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorActionPayload;
import net.methanium.veiled.server.diagnostic.OperationContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.network.*;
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


import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.session.state.GameSession;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.gameplay.meeting.NominatePayload;
import net.methanium.veiled.network.payload.match.CallEarlyEndPayload;
import net.methanium.veiled.network.payload.gameplay.action.SelectAbilityPayload;
import net.methanium.veiled.network.payload.gameplay.action.ClearAbilityDecisionPayload;
import net.methanium.veiled.network.payload.gameplay.action.PassAbilityPayload;
import net.methanium.veiled.network.payload.gameplay.meeting.ToggleHandPayload;
import net.methanium.veiled.network.payload.match.SessionEndedPayload;
import net.methanium.veiled.network.payload.gameplay.feedback.ActionResultPayload;
import net.methanium.veiled.network.payload.inventory.HandStatePayload;
import net.methanium.veiled.network.payload.match.SplashPayload;
import net.methanium.veiled.network.payload.gameplay.action.AnswerPromptPayload;
import net.methanium.veiled.network.payload.setup.roster.RosterSetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.MatchSetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.RequestMatchSetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotFailurePayload;
import net.methanium.veiled.network.payload.match.StartMatchPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import static net.methanium.veiled.network.VeiledNetworking.sendFailure;

public final class MapEditorNetworking {
    private MapEditorNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(PathEditProtocol.Request.TYPE, PathEditProtocol.Request.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(AuthoredPathWindowProtocol.Request.TYPE, AuthoredPathWindowProtocol.Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(AuthoredPathWindowProtocol.Page.TYPE, AuthoredPathWindowProtocol.Page.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PathEditProtocol.Ack.TYPE, PathEditProtocol.Ack.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.cartography.PathSourceProtocol.Request.TYPE,
            net.methanium.veiled.network.payload.cartography.PathSourceProtocol.Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.cartography.PathSourceProtocol.Page.TYPE,
            net.methanium.veiled.network.payload.cartography.PathSourceProtocol.Page.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Request.TYPE,
            net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Page.TYPE,
            net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Page.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.cartography.MapEditorIssuePageRequest.TYPE, net.methanium.veiled.network.payload.cartography.MapEditorIssuePageRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PathPreviewProtocol.Request.TYPE, PathPreviewProtocol.Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PathPreviewProtocol.Page.TYPE, PathPreviewProtocol.Page.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.cartography.MapEditorPathPreviewPayload.TYPE,
            net.methanium.veiled.network.payload.cartography.MapEditorPathPreviewPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.cartography.MapEditorIssuePagePayload.TYPE, net.methanium.veiled.network.payload.cartography.MapEditorIssuePagePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
            net.methanium.veiled.network.payload.cartography.MapEditorActionPayload.TYPE,
            net.methanium.veiled.network.payload.cartography.MapEditorActionPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.cartography.MapEditorViewPayload.TYPE,
            net.methanium.veiled.network.payload.cartography.MapEditorViewPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.cartography.MapEditorSaveProgressPayload.TYPE,
            net.methanium.veiled.network.payload.cartography.MapEditorSaveProgressPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.cartography.MapEditorClosedPayload.TYPE,
            net.methanium.veiled.network.payload.cartography.MapEditorClosedPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(AuthoredPathWindowProtocol.Request.TYPE, (payload, context) ->
            context.server().execute(() -> MapEditorViewPublisher.requestPathWindow(context.player(), payload)));
        ServerPlayNetworking.registerGlobalReceiver(PathEditProtocol.Request.TYPE, (payload, context) ->
            context.server().execute(() -> PathEditReceiver.receive(context.server(), context.player(), payload)));
        ServerPlayNetworking.registerGlobalReceiver(PathPreviewProtocol.Request.TYPE, (payload, context) ->
            context.server().execute(() -> MapEditorViewPublisher.requestPathPreview(context.player(), payload)));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.cartography.PathSourceProtocol.Request.TYPE, (payload, context) ->
            context.server().execute(() -> MapEditorViewPublisher.requestPathSource(context.player(), payload)));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Request.TYPE, (payload, context) ->
            context.server().execute(() -> MapEditorViewPublisher.requestPathWindow(context.player(), payload)));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.cartography.MapEditorIssuePageRequest.TYPE, (payload, context) ->
            context.server().execute(() -> MapEditorViewPublisher.requestPage(context.player(), payload)));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.cartography.MapEditorActionPayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                var operation = new net.methanium.veiled.server.diagnostic.OperationContext(
                    "error.veiled.operation.action", java.util.List.of("map_editor_action"));
                if (!VeiledPermissions.canAdminister(player.createCommandSourceStack())) {
                    sendFailure(player, "map_editor_action", "PERMISSION_DENIED");
                    return;
                }
                long actionRevision = -1;
                boolean transform = MapAdministrationService.requiresCartographyWork(payload.action());
                String fingerprint = payload.action() instanceof net.methanium.veiled.map.authoring.MapEditorAction.EditPathBinding binding
                    ? binding.fingerprint(payload.revision())
                    : transform ? GameplayRequestProtocol.fingerprint(player.registryAccess(), MapEditorActionPayload.CODEC, payload) : null;
                try {
                    GameManager manager = ServerRuntime.get(context.server());
                    var status = manager.mapAdmin().status(player.getUUID());
                    if (status == null || !status.sessionId().equals(payload.sessionId())) {
                        throw new GameRuleException("MAP_EDITOR_SESSION_INACTIVE");
                    }
                    var history = CartographyNetworking.operations(player.getUUID(), payload.sessionId());
                    boolean pending = history.pending(payload.operationId());
                    var previousOperation = pending ? null : history.get(payload.operationId());
                    if ((pending || previousOperation != null) && !history.matches(payload.operationId(), fingerprint)) {
                        ServerPlayNetworking.send(player, new CartographyEditorAckPayload(
                            payload.sessionId(), payload.operationId(), payload.revision(), status.draftRevision(), false));
                        sendFailure(player, "map_editor_action", "MAP_EDITOR_OPERATION_ID_CONFLICT");
                        return;
                    }
                    if (pending) return;
                    if (previousOperation != null) {
                        ServerPlayNetworking.send(player, new CartographyEditorAckPayload(
                            payload.sessionId(), payload.operationId(), payload.revision(), previousOperation.revision(), previousOperation.accepted()));
                        manager.mapAdmin().resendView(player.getUUID(), payload.sessionId());
                        if (!previousOperation.accepted())
                            sendFailure(player, "map_editor_action", "MAP_EDITOR_STALE_ACTION");
                        return;
                    }
                    operation = switch (payload.action()) {
                        case net.methanium.veiled.map.authoring.MapEditorAction.Save ignored -> new net.methanium.veiled.server.diagnostic.OperationContext(
                            "error.veiled.operation.publish_map", java.util.List.of(status.definition().id()));
                        case net.methanium.veiled.map.authoring.MapEditorAction.SaveAndExit ignored -> new net.methanium.veiled.server.diagnostic.OperationContext(
                            "error.veiled.operation.publish_map", java.util.List.of(status.definition().id()));
                        case net.methanium.veiled.map.authoring.MapEditorAction.SetGameDefault setting -> new net.methanium.veiled.server.diagnostic.OperationContext(
                            "error.veiled.operation.set_setting", java.util.List.of(setting.setting()));
                        default -> new net.methanium.veiled.server.diagnostic.OperationContext(
                            "error.veiled.operation.edit_map", java.util.List.of(status.definition().id()));
                    };
                    if (!(payload.action() instanceof net.methanium.veiled.map.authoring.MapEditorAction.Goto)
                            && status.draftRevision() != payload.revision()) {
                        manager.mapAdmin().publishWorkspaceChanged(manager.mapAdmin().workspaceFor(player.getUUID()));
                        throw new GameRuleException("MAP_EDITOR_STALE_ACTION");
                    }
                    actionRevision = status.draftRevision();
                    if (transform) {
                        beginTransform(context.server(), player, manager, payload, history, fingerprint, operation);
                        return;
                    }
                    switch (payload.action()) {
                         case net.methanium.veiled.map.authoring.MapEditorAction.RecoverSave ignored ->
                              reportMapSave(player, status.definition().id(), manager.mapOperations().recoverMapEditorSave(player), "command.veiled.maps.recovery_complete");
                         case net.methanium.veiled.map.authoring.MapEditorAction.Save ignored ->
                              reportMapSave(player, status.definition().id(), manager.mapOperations().saveMapEditor(player), "command.veiled.maps.saved");
                         case net.methanium.veiled.map.authoring.MapEditorAction.SaveDraft ignored ->
                              reportMapSave(player, status.definition().id(), manager.mapOperations().saveMapDraft(player), "command.veiled.maps.draft_saved");
                         case net.methanium.veiled.map.authoring.MapEditorAction.SaveDraftAndExit ignored ->
                              reportMapSave(player, status.definition().id(), manager.mapOperations().saveDraftAndExitMapEditor(player), "command.veiled.maps.draft_saved_closed");
                         case net.methanium.veiled.map.authoring.MapEditorAction.Exit ignored -> manager.mapOperations().exitMapEditor(player);
                         case net.methanium.veiled.map.authoring.MapEditorAction.SaveAndExit ignored ->
                              reportMapSave(player, status.definition().id(), manager.mapOperations().saveAndExitMapEditor(player), "command.veiled.maps.saved_closed");
                        case net.methanium.veiled.map.authoring.MapEditorAction.Cancel ignored -> manager.mapOperations().cancelMapEditor(player);
                        case net.methanium.veiled.map.authoring.MapEditorAction.InspectAcoustic ignored ->
                            manager.editorAcoustics().inspectEditorAcoustics(player).whenCompleteAsync((lines, failure) -> {
                                if (failure != null) sendFailure(player, "inspect_acoustic", failure);
                                else lines.forEach(line -> player.sendSystemMessage(net.minecraft.network.chat.Component.literal(line)));
                            }, context.server());
                        case net.methanium.veiled.map.authoring.MapEditorAction.FitVerticalBounds ignored ->
                            manager.editorAcoustics().fitEditorVerticalBounds(player).whenCompleteAsync((bounds, failure) -> {
                                if (failure != null) sendFailure(player, "fit_vertical_bounds", failure);
                                else player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                                    "command.veiled.map.vertical_bounds.proposed", bounds.minY(), bounds.maxY()));
                            }, context.server());
                         default -> manager.mapAdmin().applyAction(
                             player, payload.sessionId(), payload.revision(), payload.action());
                     }
                    var accepted = manager.mapAdmin().status(player.getUUID());
                    if (accepted != null) {
                        history.complete(payload.operationId(), true, accepted.draftRevision(), fingerprint);
                        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload(
                            payload.sessionId(), payload.operationId(), payload.revision(), accepted.draftRevision(), true));
                    }
                } catch (RuntimeException exception) {
                    var status = ServerRuntime.get(context.server()).mapAdmin().status(player.getUUID());
                    if (status != null && status.sessionId().equals(payload.sessionId())) {
                        // A delivery failure after mutation must not turn a committed edit into a rejection.
                        boolean committed = actionRevision >= 0 && status.draftRevision() > actionRevision;
                        var outcome = CartographyNetworking.operations(player.getUUID(), payload.sessionId()).complete(payload.operationId(), committed, status.draftRevision(), fingerprint);
                        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload(
                            payload.sessionId(), payload.operationId(), payload.revision(), outcome.revision(), outcome.accepted()));
                    }
                    sendFailure(player, "map_editor_action", operation, exception);
                }
            });
    }

    private static void beginTransform(MinecraftServer server, ServerPlayer player, GameManager manager,
            MapEditorActionPayload payload, EditorOperationHistory history, String fingerprint, OperationContext operation) {
        if (!history.begin(payload.operationId(), fingerprint)) throw VeiledOperationException.translated("screen.veiled.cartography.worker_busy");
        var work = manager.mapAdmin().transformCartography(player, payload.sessionId(), payload.revision(),
            payload.action(), CartographyNetworking.worker(server));
        work.whenComplete((committed, failure) -> {
            var workspace = manager.mapAdmin().workspaceFor(player.getUUID());
            boolean attached = workspace != null && workspace.participants().stream().anyMatch(session ->
                session.administrator().equals(player.getUUID()) && session.sessionId().equals(payload.sessionId()));
            long revision = committed != null ? committed.revision()
                : attached ? workspace.document().draftRevision() : payload.revision();
            var outcome = history.complete(payload.operationId(), committed != null, revision, fingerprint);
            if (!attached || server.getPlayerList().getPlayer(player.getUUID()) != player
                    || !VeiledPermissions.canAdminister(player.createCommandSourceStack())) return;

            if (committed != null) {
                try {
                    committed.deliverView().run();
                } catch (RuntimeException deliveryFailure) {
                    net.methanium.veiled.Veiled.LOGGER.error("Could not publish cartography edit for map {}", workspace.mapId(), deliveryFailure);
                }
            }

            ServerPlayNetworking.send(player, new CartographyEditorAckPayload(payload.sessionId(), payload.operationId(),
                payload.revision(), outcome.revision(), outcome.accepted()));
            if (failure != null) sendFailure(player, "map_editor_action", operation,
                net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure));
        });
    }

    private static void reportMapSave(net.minecraft.server.level.ServerPlayer player, String mapId,
            java.util.concurrent.CompletableFuture<Void> save, String successKey) {
        var operation = new net.methanium.veiled.server.diagnostic.OperationContext(
            successKey.startsWith("command.veiled.maps.draft_") ? "error.veiled.operation.save_draft" : "error.veiled.operation.publish_map",
            java.util.List.of(mapId));
        save.whenCompleteAsync((ignored, failure) -> {
            if (failure == null) player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(successKey));
            else sendFailure(player, "save_map", operation, failure);
        }, player.level().getServer());
    }

}

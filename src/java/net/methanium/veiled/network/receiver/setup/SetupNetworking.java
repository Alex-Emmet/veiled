package net.methanium.veiled.network.receiver.setup;

import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload;
import net.methanium.veiled.network.receiver.common.ParticipantRequestRoute;
import net.methanium.veiled.connection.JoinState;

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

public final class SetupNetworking {
    private SetupNetworking() {}

    private static void setParticipantState(SetLobbyParticipantStatePayload request, ServerPlayNetworking.Context context) {
        var actor = context.player();
        var manager = ServerRuntime.get(context.server());
        var connections = manager.connections();
        var epoch = manager.roomEpoch();
        if (!epoch.equals(request.roomEpoch())) {
            sendRosterResult(manager, actor, request, SetLobbyParticipantStatePayload.Result.Status.CONFLICT);
            return;
        }
        if (!manager.setupAccess().canOpenLobbySetup(actor)) {
            sendRosterResult(manager, actor, request, SetLobbyParticipantStatePayload.Result.Status.FORBIDDEN);
            return;
        }

        try {
            var completion = connections.setWaitingJoinState(actor.getUUID(), request.playerId(),
                connections.knownPlayerName(request.playerId()), request.state(), request.operationId(), request.expectedPreferenceRevision());
            if (!completion.isDone()) {
                sendRosterResult(manager, actor, request, connections.rosterUncertain()
                    ? SetLobbyParticipantStatePayload.Result.Status.STORAGE_UNCERTAIN
                    : SetLobbyParticipantStatePayload.Result.Status.PENDING);
            }
            completion.whenComplete((committedRevision, failure) -> {
                if (context.server().getPlayerList().getPlayer(actor.getUUID()) != actor
                        || !manager.roomEpoch().equals(epoch)) return;
                var status = failure == null ? SetLobbyParticipantStatePayload.Result.Status.COMMITTED
                    : failure instanceof net.methanium.veiled.server.setup.LobbyRosterPersistence.UnresolvedPreferenceException
                        ? SetLobbyParticipantStatePayload.Result.Status.STORAGE_UNCERTAIN
                        : SetLobbyParticipantStatePayload.Result.Status.STORAGE_FAILED;
                sendRosterResult(actor, request, status, committedRevision == null
                    ? connections.preferenceRevision() : committedRevision);
                if (failure == null && manager.setupAccess().canOpenLobbySetup(actor)) {
                    try {
                        manager.setupAccess().sendSetupSnapshot(actor, SetupSnapshotPayload.PUSH);
                    } catch (RuntimeException deliveryFailure) {
                        Veiled.LOGGER.warn("Could not send setup after committed participation change", deliveryFailure);
                    }
                }
            });
        } catch (RuntimeException failure) {
            var status = failure instanceof VeiledOperationException operation && operation.translationKey()
                    .filter("error.veiled.setup.saving"::equals).isPresent()
                ? SetLobbyParticipantStatePayload.Result.Status.BUSY
                : SetLobbyParticipantStatePayload.Result.Status.CONFLICT;
            sendRosterResult(manager, actor, request, status);
        }
    }

    private static void sendRosterResult(GameManager manager, net.minecraft.server.level.ServerPlayer player,
            SetLobbyParticipantStatePayload request, SetLobbyParticipantStatePayload.Result.Status status) {
        sendRosterResult(player, request, status, manager.connections().preferenceRevision());
    }

    private static void sendRosterResult(net.minecraft.server.level.ServerPlayer player, SetLobbyParticipantStatePayload request,
            SetLobbyParticipantStatePayload.Result.Status status, long revision) {
        try {
            ServerPlayNetworking.send(player, new SetLobbyParticipantStatePayload.Result(
                request.roomEpoch(), request.operationId(), revision, status));
        } catch (RuntimeException deliveryFailure) {
            Veiled.LOGGER.warn("Could not send roster operation result", deliveryFailure);
        }
    }

    public static void registerTypes() {
        LobbyAdministrationNetworking.registerTypes();
        PayloadTypeRegistry.serverboundPlay().register(RoomRosterPayload.Request.TYPE, RoomRosterPayload.Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RoomRosterPayload.Page.TYPE, RoomRosterPayload.Page.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload.TYPE,
            net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Command.TYPE,net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Command.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Upload.TYPE,net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Upload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Finish.TYPE,net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Finish.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Request.TYPE,net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Status.TYPE,net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Status.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Info.TYPE,net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Info.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Chunk.TYPE,net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Chunk.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SelectionLedgerPayload.Discover.TYPE, SelectionLedgerPayload.Discover.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SelectionLedgerPayload.Discovered.TYPE, SelectionLedgerPayload.Discovered.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SelectionLedgerPayload.Refresh.TYPE, SelectionLedgerPayload.Refresh.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SelectionLedgerPayload.RefreshResult.TYPE, SelectionLedgerPayload.RefreshResult.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload.TYPE,
            net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload.Result.TYPE,
            net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload.Result.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload.TYPE,net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload.Cancel.TYPE,net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload.Cancel.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.TYPE,
            net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.StartMatchResultPayload.TYPE,
            net.methanium.veiled.network.payload.match.StartMatchResultPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Request.TYPE,
            net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Result.TYPE,
            net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Result.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.snapshot.ApplySetupPayload.TYPE,
            net.methanium.veiled.network.payload.setup.snapshot.ApplySetupPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload.TYPE,
            net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.room.RoomViewPayload.TYPE,
            net.methanium.veiled.network.payload.setup.room.RoomViewPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.room.LobbySetupAccessPayload.TYPE,
            net.methanium.veiled.network.payload.setup.room.LobbySetupAccessPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.room.SetLobbyParticipantStatePayload.TYPE,
            net.methanium.veiled.network.payload.setup.room.SetLobbyParticipantStatePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SetLobbyParticipantStatePayload.Result.TYPE,
            SetLobbyParticipantStatePayload.Result.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(MatchSetupPayload.TYPE, MatchSetupPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RequestMatchSetupPayload.TYPE, RequestMatchSetupPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SetupSnapshotPayload.TYPE, SetupSnapshotPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SetupSnapshotFailurePayload.TYPE, SetupSnapshotFailurePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(StartMatchPayload.TYPE, StartMatchPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RosterSetupPayload.TYPE, RosterSetupPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.settings.GameSettingsPayload.TYPE,
            net.methanium.veiled.network.payload.setup.settings.GameSettingsPayload.CODEC);
    }

    public static void registerServer() {
        LobbyAdministrationNetworking.registerServer();
        ServerPlayNetworking.registerGlobalReceiver(RoomRosterPayload.Request.TYPE,
            (payload, context) -> ServerRuntime.get(context.server()).roomPresence().requestRoster(context.player(), payload));
        ParticipantRequestRoute.READY.register((p, c) -> ServerRuntime.get(c.server()).roomPresence().publishReady(c.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Command.TYPE,(p,c) -> ServerRuntime.get(c.server()).panoramaService().command(c.player(),p));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Upload.TYPE,(p,c) -> ServerRuntime.get(c.server()).panoramaService().upload(c.player(),p));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Finish.TYPE,(p,c) -> ServerRuntime.get(c.server()).panoramaService().finish(c.player(),p));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Request.TYPE,(p,c) -> ServerRuntime.get(c.server()).panoramaService().request(c.player(),p));
        ServerPlayNetworking.registerGlobalReceiver(SelectionLedgerPayload.Discover.TYPE,
            (p, c) -> ServerRuntime.get(c.server()).discoverHostedMapLedger(c.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(SelectionLedgerPayload.Refresh.TYPE,
            (p, c) -> ServerRuntime.get(c.server()).refreshHostedMapLedger(c.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload.TYPE,
            (p, c) -> ServerRuntime.get(c.server()).selectHostedMap(c.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload.Cancel.TYPE,(p,c) -> ServerRuntime.get(c.server()).cancelHostedMap(c.player(),p));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Request.TYPE,
            (payload, context) -> {
                var manager = ServerRuntime.get(context.server());
                var player = context.player();
                manager.setupApplications().preview(player, payload).thenAccept(result -> {
                    if (context.server().getPlayerList().getPlayer(player.getUUID()) == player
                            && manager.roomEpoch().equals(payload.command().roomEpoch())) {
                        ServerPlayNetworking.send(player, result);
                    }
                });
            });
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.snapshot.ApplySetupPayload.TYPE,
            (payload, context) -> {
                var manager = ServerRuntime.get(context.server());
                manager.setupApplications().apply(context.player(), payload)
                    .thenAccept(result -> {
                        if (manager.roomEpoch().equals(payload.roomEpoch())) manager.setupAccess().sendSetupResult(context.player(), result);
                    });
            });
        ServerPlayNetworking.registerGlobalReceiver(SetLobbyParticipantStatePayload.TYPE, SetupNetworking::setParticipantState);
        ServerPlayNetworking.registerGlobalReceiver(RequestMatchSetupPayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                var manager = ServerRuntime.get(context.server());
                if (!manager.setupAccess().canOpenLobbySetup(player)) {
                    ServerPlayNetworking.send(player, new SetupSnapshotFailurePayload(payload.requestId(), "error.veiled.setup.unavailable"));
                    return;
                }
                manager.setupAccess().sendSetupSnapshot(player, payload.requestId());
            } catch (RuntimeException exception) {
                Veiled.LOGGER.error("Could not send match setup snapshot to {}", player.getUUID(), exception);
                try { ServerPlayNetworking.send(player, new SetupSnapshotFailurePayload(payload.requestId(), "error.veiled.setup.snapshot_failed")); }
                catch (RuntimeException deliveryFailure) { Veiled.LOGGER.warn("Setup failure response could not be sent to {}", player.getUUID(), deliveryFailure); }
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(StartMatchPayload.TYPE, (payload, context) -> {
            var manager = ServerRuntime.get(context.server());
            ServerPlayNetworking.send(context.player(), new net.methanium.veiled.network.payload.match.StartMatchResultPayload(manager.setupApplications().start(context.player(), payload)));
            if (manager.setupAccess().canOpenLobbySetup(context.player())) manager.setupAccess().sendSetupSnapshot(context.player(), SetupSnapshotPayload.PUSH);
        });
    }
}

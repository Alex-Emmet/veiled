package net.methanium.veiled.network.receiver.spatial;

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
import net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload;
import net.methanium.veiled.network.payload.spatial.LobbyDestinationsPayload;
import net.methanium.veiled.network.payload.spatial.SelectLobbyDestinationPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.server.connection.network.AdmissionDecision;
import net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.network.payload.cartography.UpcomingCartographyUnavailablePayload;


public final class SpatialNetworking {
    private SpatialNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.clientboundPlay().register(LocalLanternProxyPayload.TYPE, LocalLanternProxyPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LanternEmitterPayload.TYPE, LanternEmitterPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LiveMapPagesProtocol.Root.TYPE, LiveMapPagesProtocol.Root.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(UpcomingCartographyUnavailablePayload.TYPE, UpcomingCartographyUnavailablePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LiveMapPagesProtocol.Reply.TYPE, LiveMapPagesProtocol.Reply.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(LiveMapPagesProtocol.Request.TYPE, LiveMapPagesProtocol.Request.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(LiveMapPagesProtocol.Cancel.TYPE, LiveMapPagesProtocol.Cancel.CODEC);
        PayloadTypeRegistry.clientboundConfiguration().register(net.methanium.veiled.network.payload.spatial.SpatialProtocolPayload.TYPE,
            net.methanium.veiled.network.payload.spatial.SpatialProtocolPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.spatial.LiveCartographyManifestPayload.TYPE,
            net.methanium.veiled.network.payload.spatial.LiveCartographyManifestPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.spatial.LiveCartographyFragmentPayload.TYPE,
            net.methanium.veiled.network.payload.spatial.LiveCartographyFragmentPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.spatial.LiveCartographyRequestPayload.TYPE,
            net.methanium.veiled.network.payload.spatial.LiveCartographyRequestPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.spatial.SpatialContextPayload.TYPE,
            net.methanium.veiled.network.payload.spatial.SpatialContextPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.spatial.GuidancePayload.TYPE,
            net.methanium.veiled.network.payload.spatial.GuidancePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LobbyDestinationsPayload.TYPE, LobbyDestinationsPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SelectLobbyDestinationPayload.TYPE, SelectLobbyDestinationPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LobbyTutorialStatusPayload.TYPE, LobbyTutorialStatusPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(LobbyTutorialActionPayload.TYPE, LobbyTutorialActionPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(LiveMapPagesProtocol.Request.TYPE, (payload, context) -> {
            var runtime = ServerRuntime.get(context.server());
            if (!runtime.publishedCartography().requestPage(context.player(), payload))
                runtime.spatialAssets().requestLiveMapPage(context.player(), payload);
        });
        ServerPlayNetworking.registerGlobalReceiver(LiveMapPagesProtocol.Cancel.TYPE, (payload, context) -> {
            var runtime = ServerRuntime.get(context.server());
            if (!runtime.publishedCartography().cancelPage(context.player(), payload))
                runtime.spatialAssets().cancelLiveMapView(context.player(), payload);
        });
        ServerPlayNetworking.registerGlobalReceiver(LobbyTutorialActionPayload.TYPE, (payload, context) -> {
            var traffic = payload.action() == LobbyTutorialActionPayload.Action.REPLAY ? Traffic.READ : Traffic.PRIVATE;
            if (!admitLobby(context, traffic)) return;
            var manager = ServerRuntime.get(context.server());
            manager.tutorials().request(context.player(), payload,
                () -> manager.participantNetwork().admitFeedback(context.server(), context.player()));
        });
        ServerPlayNetworking.registerGlobalReceiver(SelectLobbyDestinationPayload.TYPE, (payload, context) -> {
            if (!admitLobby(context, Traffic.READ)) return;
            var manager = ServerRuntime.get(context.server());
            var result = manager.lobbyAccess().selectDestination(context.player(), payload);
            String message = switch (result) {
                case ACCEPTED -> null;
                case STALE_CONTEXT -> "message.veiled.lobby.destination_stale";
                case UNAVAILABLE -> "message.veiled.lobby.destination_unavailable";
                case UNKNOWN_LOCATION -> "message.veiled.lobby.destination_unknown";
            };
            if (message != null && manager.participantNetwork().admitFeedback(context.server(), context.player())) {
                context.player().sendSystemMessage(Component.translatable(message));
            }
        });
    }

    private static boolean admitLobby(ServerPlayNetworking.Context context, Traffic traffic) {
        var network = ServerRuntime.get(context.server()).participantNetwork();
        var decision = network.tryAdmit(context.server(), context.player(), traffic);
        if (decision instanceof AdmissionDecision.Admitted) return true;
        if (decision instanceof AdmissionDecision.Deferred && network.admitFeedback(context.server(), context.player())) {
            context.player().sendSystemMessage(Component.translatable("message.veiled.lobby.request_busy"));
        }
        return false;
    }
}

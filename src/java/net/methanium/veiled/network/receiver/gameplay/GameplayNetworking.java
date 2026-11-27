package net.methanium.veiled.network.receiver.gameplay;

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
import static net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic.*;

public final class GameplayNetworking {
    private GameplayNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.clientboundPlay().register(PortalProjectionPayload.Header.TYPE, PortalProjectionPayload.Header.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PortalProjectionPayload.Page.TYPE, PortalProjectionPayload.Page.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PortalProjectionPayload.Request.TYPE, PortalProjectionPayload.Request.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PortalProjectionPayload.Installed.TYPE, PortalProjectionPayload.Installed.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(GameplayRequestProtocol.Control.TYPE, GameplayRequestProtocol.Control.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(GameplayRequestProtocol.Scope.TYPE, GameplayRequestProtocol.Scope.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(GameplayRequestProtocol.Window.TYPE, GameplayRequestProtocol.Window.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(GameplayRequestProtocol.Receipt.TYPE, GameplayRequestProtocol.Receipt.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.spatial.LocatorPresentationPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.spatial.LocatorPresentationPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.LobbyPresencePayload.TYPE,
            net.methanium.veiled.network.payload.match.LobbyPresencePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.PlayerPresenceSnapshotPayload.TYPE,
            net.methanium.veiled.network.payload.match.PlayerPresenceSnapshotPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.ObserverMatchViewPayload.TYPE,
            net.methanium.veiled.network.payload.match.ObserverMatchViewPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.gameplay.spatial.KnockDoorPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.spatial.KnockDoorPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.spatial.KnockAvailabilityPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.spatial.KnockAvailabilityPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.spatial.NavigationAccessPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.spatial.NavigationAccessPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.MatchClientLoadingPayload.TYPE,
            net.methanium.veiled.network.payload.match.MatchClientLoadingPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.MatchPortalLoadingPayload.TYPE,
            net.methanium.veiled.network.payload.match.MatchPortalLoadingPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.match.MatchClientReadyPayload.TYPE,
            net.methanium.veiled.network.payload.match.MatchClientReadyPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.MatchClockPayload.TYPE,
            net.methanium.veiled.network.payload.match.MatchClockPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.PublicMatchViewPayload.TYPE,
            net.methanium.veiled.network.payload.match.PublicMatchViewPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload.TYPE,
            net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.spatial.NavigationRoutePayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.spatial.NavigationRoutePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.spatial.VoiceGainSnapshotPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.spatial.VoiceGainSnapshotPayload.CODEC);
        PayloadTypeRegistry
            .serverboundPlay()
            .register(
                ToggleHandPayload.TYPE,
                ToggleHandPayload.CODEC
            );
        PayloadTypeRegistry
            .serverboundPlay()
            .register(
                SelectAbilityPayload.TYPE,
                SelectAbilityPayload.CODEC
            );
        PayloadTypeRegistry
            .serverboundPlay()
            .register(
                ClearAbilityDecisionPayload.TYPE,
                ClearAbilityDecisionPayload.CODEC
            );
        PayloadTypeRegistry.serverboundPlay().register(PassAbilityPayload.TYPE, PassAbilityPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CallEarlyEndPayload.TYPE, CallEarlyEndPayload.CODEC);
        PayloadTypeRegistry
            .serverboundPlay()
            .register(
                NominatePayload.TYPE,
                NominatePayload.CODEC
            );
        PayloadTypeRegistry
            .serverboundPlay()
            .register(
                AnswerPromptPayload.TYPE,
                AnswerPromptPayload.CODEC
            );
        PayloadTypeRegistry
            .clientboundPlay()
            .register(
                SessionEndedPayload.TYPE,
                SessionEndedPayload.CODEC
            );
        PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.match.MatchLifecyclePayload.TYPE,
            net.methanium.veiled.network.payload.match.MatchLifecyclePayload.CODEC);
        PayloadTypeRegistry
            .clientboundPlay()
            .register(
                ActionResultPayload.TYPE,
                ActionResultPayload.CODEC
            );
        PayloadTypeRegistry.clientboundPlay().register(SplashPayload.TYPE, SplashPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.feedback.InteractionFeedbackPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.feedback.InteractionFeedbackPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.feedback.FingerprintResultPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.feedback.FingerprintResultPayload.CODEC);
    }

    public static void registerServer() {
        net.methanium.veiled.infrastructure.acoustic.access.PortalProjectionTransport.registerReceivers();
        ServerPlayNetworking.registerGlobalReceiver(GameplayRequestProtocol.Control.TYPE, (payload, context) ->
            ServerRuntime.get(context.server()).participantNetwork().control(context.server(), context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(KnockDoorPayload.TYPE, (payload, context) -> {
            var manager = ServerRuntime.get(context.server());
            if (manager.participantNetwork().admit(context.server(), context.player(), BROADCAST))
                manager.matchPortals().knockOnMatchDoor(context.player(), payload.position());
        });
        ServerPlayNetworking.registerGlobalReceiver(NavigationGraphRequestPayload.TYPE, (payload, context) -> {
            var manager = ServerRuntime.get(context.server());
            if (manager.participantNetwork().admit(context.server(), context.player(), READ))
                manager.spatialAssets().requestNavigationGraph(context.player(), payload.matchId(), payload.contextSequence(), payload.hash(), payload.address());
        });
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.match.MatchClientReadyPayload.TYPE, (payload, context) -> {
            var manager = ServerRuntime.get(context.server());
            if (manager.participantNetwork().admit(context.server(), context.player(), READY))
                manager.startup().clientReady(context.player().getUUID(), payload.matchId(), payload.token());
        });
        ServerPlayNetworking.registerGlobalReceiver(ToggleHandPayload.TYPE, (payload, context) ->
            mutate(context, BROADCAST, "toggle_hand", payload.header(), ToggleHandPayload.CODEC, payload, manager ->
                manager.connections().toggleHand(context.player().getUUID(), payload.gesture())));
        ServerPlayNetworking.registerGlobalReceiver(CallEarlyEndPayload.TYPE, (payload, context) ->
            mutate(context, BROADCAST, "call_early_end", payload.header(), CallEarlyEndPayload.CODEC, payload, manager ->
                manager.matchActions().callEarlyEnd(payload.matchId(), context.player().getUUID())));
        ServerPlayNetworking.registerGlobalReceiver(NominatePayload.TYPE, (payload, context) ->
            mutate(context, BROADCAST, "nominate", payload.header(), NominatePayload.CODEC, payload, manager ->
                manager.matchActions().nominate(payload.matchId(), context.player().getUUID(), payload.nominee())));
        ServerPlayNetworking.registerGlobalReceiver(SelectAbilityPayload.TYPE, (payload, context) ->
            mutate(context, PRIVATE, "select_ability", payload.header(), SelectAbilityPayload.CODEC, payload, manager ->
                manager.matchActions().selectAbility(payload.matchId(), context.player().getUUID(),
                    SessionAdmission.actionHandle(context, payload.matchId(), payload.round(), payload.actionHandle()), payload.target().toDomain())));
        ServerPlayNetworking.registerGlobalReceiver(ClearAbilityDecisionPayload.TYPE, (payload, context) ->
            mutate(context, PRIVATE, "clear_ability_decision", payload.header(), ClearAbilityDecisionPayload.CODEC, payload, manager ->
                manager.matchActions().clearAbilityDecision(payload.matchId(), context.player().getUUID(),
                    SessionAdmission.actionHandle(context, payload.matchId(), payload.round(), payload.actionHandle()))));
        ServerPlayNetworking.registerGlobalReceiver(PassAbilityPayload.TYPE, (payload, context) ->
            mutate(context, PRIVATE, "pass_ability", payload.header(), PassAbilityPayload.CODEC, payload, manager ->
                manager.matchActions().passAbility(payload.matchId(), context.player().getUUID(),
                    SessionAdmission.actionHandle(context, payload.matchId(), payload.round(), payload.actionHandle()))));
        ServerPlayNetworking.registerGlobalReceiver(AnswerPromptPayload.TYPE, (payload, context) ->
            mutate(context, PRIVATE, "answer_prompt", payload.header(), AnswerPromptPayload.CODEC, payload, manager -> {
                var handle = SessionAdmission.promptHandle(context, payload.matchId(), payload.promptId());
                if (payload.skipped()) manager.matchActions().skipPrompt(payload.matchId(), context.player().getUUID(), handle);
                else manager.matchActions().answerPrompt(payload.matchId(), context.player().getUUID(), handle, payload.target().toDomain());
            }));
    }

    private static <P extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> void mutate(
            ServerPlayNetworking.Context context, net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic traffic,
            String action, GameplayRequestHeader header,
            net.minecraft.network.codec.StreamCodec<net.minecraft.network.RegistryFriendlyByteBuf, P> codec,
            P payload, java.util.function.Consumer<GameManager> operation) {
        var manager = ServerRuntime.get(context.server());
        manager.participantNetwork().submit(context.server(), context.player(), manager.session(), traffic, header, codec,
            payload, action, () -> operation.accept(manager));
    }
}

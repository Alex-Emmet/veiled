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
import net.methanium.veiled.network.payload.gameplay.action.ConfirmNightResponsePayload;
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

public final class GameplayNetworking {
    private GameplayNetworking() {}

    public static void registerTypes() {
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
        PayloadTypeRegistry.serverboundPlay().register(ConfirmNightResponsePayload.TYPE, ConfirmNightResponsePayload.CODEC);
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
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.gameplay.spatial.KnockDoorPayload.TYPE,
            (payload, context) -> ServerRuntime.get(context.server()).matchPortals().knockOnMatchDoor(context.player(), payload.position()));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload.TYPE,
            (payload, context) -> ServerRuntime.get(context.server()).spatialAssets().requestNavigationGraph(
                 context.player(), payload.matchId(), payload.contextSequence(), payload.hash()));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.match.MatchClientReadyPayload.TYPE,
            (payload, context) -> ServerRuntime.get(context.server()).startup().clientReady(
                context.player().getUUID(), payload.matchId(), payload.token()));
        ServerPlayNetworking
            .registerGlobalReceiver(
                ToggleHandPayload.TYPE,
                (payload, context) -> {
                    GameManager manager =
                        ServerRuntime.get(
                            context.server()
                        );

                    try {
                        manager.connections().toggleHand(context.player().getUUID(), payload.gesture());
                    } catch (RuntimeException exception) {
                        sendFailure(context.player(), "toggle_hand", exception);
                        manager.connections().resynchronize(context.player().getUUID());
                    }
                }
            );
        ServerPlayNetworking.registerGlobalReceiver(CallEarlyEndPayload.TYPE, (payload, context) -> {
            GameManager manager = ServerRuntime.get(context.server());
            try {
                manager.matchActions().callEarlyEnd(payload.matchId(), context.player().getUUID());
            } catch (RuntimeException exception) {
                sendFailure(context.player(), "call_early_end", exception);
                manager.connections().resynchronize(context.player().getUUID());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(
            NominatePayload.TYPE,
            (payload, context) -> {
                try {
                    ServerRuntime.get(context.server()).matchActions().nominate(payload.matchId(), context.player().getUUID(), payload.nominee());
                } catch (RuntimeException exception) {
                    sendFailure(context.player(), "nominate", exception);
                    ServerRuntime.get(context.server()).connections().resynchronize(context.player().getUUID());
                }
            }
        );
        ServerPlayNetworking.registerGlobalReceiver(
            SelectAbilityPayload.TYPE,
            (payload, context) -> {
                try {
                    AbilityTarget target = payload.target().toDomain();
                    ServerRuntime.get(context.server()).matchActions().selectAbility(
                        payload.matchId(), context.player().getUUID(), SessionAdmission.actionHandle(context, payload.matchId(), payload.round(), payload.actionHandle()), target);
                } catch (RuntimeException exception) {
                    sendFailure(context.player(), "select_ability", exception);
                    ServerRuntime.get(context.server()).connections().resynchronize(context.player().getUUID());
                }
            }
        );
        ServerPlayNetworking.registerGlobalReceiver(
            ClearAbilityDecisionPayload.TYPE,
            (payload, context) -> {
                try {
                    ServerRuntime.get(context.server()).matchActions().clearAbilityDecision(
                        payload.matchId(), context.player().getUUID(), SessionAdmission.actionHandle(context, payload.matchId(), payload.round(), payload.actionHandle()));
                } catch (RuntimeException exception) {
                    sendFailure(context.player(), "clear_ability_decision", exception);
                    ServerRuntime.get(context.server()).connections().resynchronize(context.player().getUUID());
                }
            }
        );
        ServerPlayNetworking.registerGlobalReceiver(PassAbilityPayload.TYPE, (payload, context) -> {
            GameManager manager = ServerRuntime.get(context.server());
            try {
                manager.matchActions().passAbility(payload.matchId(), context.player().getUUID(), SessionAdmission.actionHandle(context, payload.matchId(), payload.round(), payload.actionHandle()));
            } catch (RuntimeException exception) {
                sendFailure(context.player(), "pass_ability", exception);
                manager.connections().resynchronize(context.player().getUUID());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(ConfirmNightResponsePayload.TYPE, (payload, context) -> {
            var manager = ServerRuntime.get(context.server());
            try {
                manager.matchActions().confirmNightResponse(payload.matchId(), context.player().getUUID(), payload.round(), payload.seenRevision());
            } catch (RuntimeException exception) {
                sendFailure(context.player(), "confirm_night_response", exception);
                manager.connections().resynchronize(context.player().getUUID());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(
            AnswerPromptPayload.TYPE,
            (payload, context) -> {
                GameManager manager = ServerRuntime.get(context.server());
                try {
                    if (payload.skipped()) {
                        manager.matchActions().skipPrompt(payload.matchId(), context.player().getUUID(), SessionAdmission.promptHandle(context, payload.matchId(), payload.promptId()));
                    } else {
                        manager.matchActions().answerPrompt(payload.matchId(), context.player().getUUID(), SessionAdmission.promptHandle(context, payload.matchId(), payload.promptId()),
                            payload.target().toDomain());
                    }
                } catch (RuntimeException exception) {
                    sendFailure(context.player(), "answer_prompt", exception);
                    manager.connections().resynchronize(context.player().getUUID());
                }
            }
        );
    }
}

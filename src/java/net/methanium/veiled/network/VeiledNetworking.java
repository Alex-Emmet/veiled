package net.methanium.veiled.network;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.GameViewPayload;
import net.methanium.veiled.network.payload.NominatePayload;
import net.methanium.veiled.network.payload.ReadyPayload;
import net.methanium.veiled.network.payload.SelectAbilityPayload;
import net.methanium.veiled.network.payload.ClearAbilitySelectionPayload;
import net.methanium.veiled.network.payload.ToggleHandPayload;
import net.methanium.veiled.network.payload.SessionEndedPayload;
import net.methanium.veiled.network.payload.ActionResultPayload;
import net.methanium.veiled.network.payload.HandStatePayload;
import net.methanium.veiled.network.payload.SplashPayload;
import net.methanium.veiled.network.payload.AnswerPromptPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.GameRuleException;
import net.methanium.veiled.game.ability.AbilityTarget;

public final class VeiledNetworking {
    private VeiledNetworking() {}

    public static void registerPayloadTypes() {
        PayloadTypeRegistry
            .serverboundPlay()
            .register(
                ReadyPayload.TYPE,
                ReadyPayload.CODEC
            );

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
                ClearAbilitySelectionPayload.TYPE,
                ClearAbilitySelectionPayload.CODEC
            );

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
                GameViewPayload.TYPE,
                GameViewPayload.CODEC
            );

        PayloadTypeRegistry
            .clientboundPlay()
            .register(
                SessionEndedPayload.TYPE,
                SessionEndedPayload.CODEC
            );
        PayloadTypeRegistry
            .clientboundPlay()
            .register(
                ActionResultPayload.TYPE,
                ActionResultPayload.CODEC
            );
        PayloadTypeRegistry
            .clientboundPlay()
            .register(
                HandStatePayload.TYPE,
                HandStatePayload.CODEC
            );
        PayloadTypeRegistry.clientboundPlay().register(SplashPayload.TYPE, SplashPayload.CODEC);
    }

    public static void registerServerReceivers() {
        ServerPlayNetworking.registerGlobalReceiver(
            ReadyPayload.TYPE,
            (payload, context) -> {
                try {
                    ServerRuntime.get(context.server()).ready(context.player().getUUID());
                } catch (GameRuleException exception) {
                    sendFailure(context.player(), "ready", exception);
                    ServerRuntime.get(context.server()).resynchronize(context.player().getUUID());
                }
            }
        );

        ServerPlayNetworking
            .registerGlobalReceiver(
                ToggleHandPayload.TYPE,
                (payload, context) -> {
                    GameManager manager =
                        ServerRuntime.get(
                            context.server()
                        );

                    try {
                        manager.toggleHand(context.player().getUUID());
                    } catch (GameRuleException exception) {
                        sendFailure(context.player(), "toggle_hand", exception);
                        manager.resynchronize(context.player().getUUID());
                    }
                }
            );

        ServerPlayNetworking.registerGlobalReceiver(
            NominatePayload.TYPE,
            (payload, context) -> {
                try {
                    ServerRuntime.get(context.server()).nominate(context.player().getUUID(), payload.nominee());
                } catch (GameRuleException exception) {
                    sendFailure(context.player(), "nominate", exception);
                    ServerRuntime.get(context.server()).resynchronize(context.player().getUUID());
                }
            }
        );

        ServerPlayNetworking.registerGlobalReceiver(
            SelectAbilityPayload.TYPE,
            (payload, context) -> {
                try {
                    AbilityTarget target = AbilityTargetJson.decode(payload.targetJson());
                    ServerRuntime.get(context.server()).selectAbility(
                        context.player().getUUID(), payload.abilityInstance(), target);
                } catch (GameRuleException exception) {
                    sendFailure(context.player(), "select_ability", exception);
                    ServerRuntime.get(context.server()).resynchronize(context.player().getUUID());
                }
            }
        );

        ServerPlayNetworking.registerGlobalReceiver(
            ClearAbilitySelectionPayload.TYPE,
            (payload, context) -> {
                try {
                    ServerRuntime.get(context.server()).clearAbilitySelection(
                        context.player().getUUID(), payload.abilityInstance());
                } catch (GameRuleException exception) {
                    sendFailure(context.player(), "clear_ability", exception);
                    ServerRuntime.get(context.server()).resynchronize(context.player().getUUID());
                }
            }
        );

        ServerPlayNetworking.registerGlobalReceiver(
            AnswerPromptPayload.TYPE,
            (payload, context) -> {
                GameManager manager = ServerRuntime.get(context.server());
                try {
                    if (payload.skipped()) {
                        manager.skipPrompt(context.player().getUUID(), payload.promptId());
                    } else {
                        manager.answerPrompt(context.player().getUUID(), payload.promptId(),
                            AbilityTargetJson.decode(payload.targetJson()));
                    }
                } catch (GameRuleException exception) {
                    sendFailure(context.player(), "answer_prompt", exception);
                    manager.resynchronize(context.player().getUUID());
                }
            }
        );
    }

    private static void sendFailure(net.minecraft.server.level.ServerPlayer player,
            String action, GameRuleException exception) {
        ServerPlayNetworking.send(player, new ActionResultPayload(action, false, exception.getMessage()));
    }
}

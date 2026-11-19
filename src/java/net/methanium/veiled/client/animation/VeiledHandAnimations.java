package net.methanium.veiled.client.animation;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.session.*;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.zigythebird.playeranim.api.PlayerAnimationAccess;
import com.zigythebird.playeranim.api.PlayerAnimationFactory;
import com.zigythebird.playeranim.animation.PlayerAnimationController;
import com.zigythebird.playeranimcore.api.firstPerson.FirstPersonConfiguration;
import com.zigythebird.playeranimcore.api.firstPerson.FirstPersonMode;
import com.zigythebird.playeranimcore.animation.layered.modifier.FirstPersonOffsetModifier;
import com.zigythebird.playeranimcore.enums.PlayState;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.session.ClientHandState;
import net.methanium.veiled.game.mechanics.meeting.HandState;

public final class VeiledHandAnimations {
    private static final Identifier LAYER_ID = Veiled.id("hand_animation");
    private static final Identifier RAISE_LEFT_HAND = Veiled.id("raise_left_hand");
    private static final Identifier LEFT_HAND_UP = Veiled.id("left_hand_up");
    private static final Identifier LOWER_LEFT_HAND = Veiled.id("lower_left_hand");
    private static final Identifier RAISE_RIGHT_HAND = Veiled.id("raise_right_hand");
    private static final Identifier RIGHT_HAND_UP = Veiled.id("right_hand_up");
    private static final Identifier LOWER_RIGHT_HAND = Veiled.id("lower_right_hand");
    private static final Identifier POINT_LEFT_HAND = Veiled.id("point_left_hand");
    private static final Identifier LEFT_HAND_POINTING = Veiled.id("left_hand_pointing");
    private static final Identifier LOWER_POINT_LEFT_HAND = Veiled.id("lower_point_left_hand");
    private static final Identifier POINT_RIGHT_HAND = Veiled.id("point_right_hand");
    private static final Identifier RIGHT_HAND_POINTING = Veiled.id("right_hand_pointing");
    private static final Identifier LOWER_POINT_RIGHT_HAND = Veiled.id("lower_point_right_hand");
    private static final Identifier RAISED_TO_POINT_LEFT_HAND = Veiled.id("raised_to_point_left_hand");
    private static final Identifier RAISED_TO_POINT_RIGHT_HAND = Veiled.id("raised_to_point_right_hand");
    private static final Identifier POINT_TO_RAISED_LEFT_HAND = Veiled.id("point_to_raised_left_hand");
    private static final Identifier POINT_TO_RAISED_RIGHT_HAND = Veiled.id("point_to_raised_right_hand");
    private static final Map<UUID, AppliedState> APPLIED = new HashMap<>();

    private record AppliedState(HandState state, HumanoidArm mainArm) {}

    private VeiledHandAnimations() {}

    public static void register() {
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(
            LAYER_ID,
            1500,
            player -> {
                PlayerAnimationController controller =
                    new PlayerAnimationController(
                        player,
                        (animationController, state, animationSetter) ->
                            PlayState.STOP
                    );

                controller.setFirstPersonMode(
                    FirstPersonMode.THIRD_PERSON_MODEL
                );
                controller.setFirstPersonConfiguration(
                    new FirstPersonConfiguration()
                        .setShowLeftArm(player.getMainArm() == HumanoidArm.LEFT)
                        .setShowRightArm(player.getMainArm() == HumanoidArm.RIGHT)
                );
                controller.setFirstPersonFollowsCamera(true);
                controller.setFirstPersonTransitionLength(3);
                controller.addModifierLast(
                    new FirstPersonOffsetModifier()
                );

                return controller;
            }
        );
        ClientTickEvents.END_CLIENT_TICK.register(VeiledHandAnimations::tick);
    }

    private static void tick(Minecraft client) {
        if (client.level == null) {
            APPLIED.clear();
            return;
        }

        Set<UUID> visiblePlayers = new HashSet<>();
        for (AbstractClientPlayer player : client.level.players()) {
            UUID playerId = player.getUUID();
            visiblePlayers.add(playerId);
            HandState desired = desiredState(client, playerId);
            HumanoidArm mainArm = player.getMainArm();
            AppliedState previous = APPLIED.get(playerId);
            if (previous == null) {
                applyInitialState(player, desired, mainArm);
            } else if (previous.state() != desired) {
                applyTransition(player, previous.state(), desired, mainArm);
            } else if (previous.mainArm() != mainArm) {
                applyInitialState(player, desired, mainArm);
            }
            if (previous == null || previous.mainArm() != mainArm) {
                configureFirstPerson(player, mainArm);
            }
            APPLIED.put(playerId, new AppliedState(desired, mainArm));
        }
        APPLIED.keySet().removeIf(id -> !visiblePlayers.contains(id));
    }

    private static HandState desiredState(Minecraft client, UUID playerId) {
        if (client.level != null) {
            var player = client.level.getPlayerByUUID(playerId);
            if (player != null && player.isUsingItem()
                    && net.methanium.veiled.item.VeiledItems.kind(player.getUseItem().getItem())
                        == net.methanium.veiled.game.items.item.model.ItemKind.CAMERA) {
                return HandState.DOWN;
            }
        }
        if (client.player != null && client.player.getUUID().equals(playerId)
                && net.methanium.veiled.client.editor.ClientMapEditorState.view() != null
                && net.methanium.veiled.client.editor.ClientMapEditorState.pointing()) {
            return HandState.POINTING;
        }
        return ClientHandState.get(playerId);
    }

    private static void applyInitialState(
        AbstractClientPlayer player,
        HandState state,
        HumanoidArm mainArm
    ) {
        PlayerAnimationController controller = controller(player);
        if (controller == null) return;
        if (state == HandState.UP) {
            controller.triggerAnimation(
                mainArm == HumanoidArm.LEFT ? LEFT_HAND_UP : RIGHT_HAND_UP
            );
        }
        else if (state == HandState.POINTING) {
            controller.triggerAnimation(
                mainArm == HumanoidArm.LEFT ? LEFT_HAND_POINTING : RIGHT_HAND_POINTING
            );
        }
        else controller.stop();
    }

    private static void applyTransition(
        AbstractClientPlayer player,
        HandState previous,
        HandState state,
        HumanoidArm mainArm
    ) {
        PlayerAnimationController controller = controller(player);
        if (controller == null) return;
        boolean left = mainArm == HumanoidArm.LEFT;
        Identifier animation = switch (state) {
            case UP -> previous == HandState.POINTING
                ? (left ? POINT_TO_RAISED_LEFT_HAND : POINT_TO_RAISED_RIGHT_HAND)
                : (left ? RAISE_LEFT_HAND : RAISE_RIGHT_HAND);
            case POINTING -> previous == HandState.UP
                ? (left ? RAISED_TO_POINT_LEFT_HAND : RAISED_TO_POINT_RIGHT_HAND)
                : (left ? POINT_LEFT_HAND : POINT_RIGHT_HAND);
            case DOWN -> previous == HandState.POINTING
                ? (left ? LOWER_POINT_LEFT_HAND : LOWER_POINT_RIGHT_HAND)
                : (left ? LOWER_LEFT_HAND : LOWER_RIGHT_HAND);
        };
        controller.triggerAnimation(animation);
    }

    private static void configureFirstPerson(
        AbstractClientPlayer player,
        HumanoidArm mainArm
    ) {
        PlayerAnimationController controller = controller(player);
        if (controller == null) return;
        controller.setFirstPersonConfiguration(
            new FirstPersonConfiguration()
                .setShowLeftArm(mainArm == HumanoidArm.LEFT)
                .setShowRightArm(mainArm == HumanoidArm.RIGHT)
        );
    }

    private static PlayerAnimationController controller(AbstractClientPlayer player) {
        var layer = PlayerAnimationAccess.getPlayerAnimationLayer(player, LAYER_ID);
        return layer instanceof PlayerAnimationController animationController
            ? animationController
            : null;
    }

    public static void clear() { APPLIED.clear(); }
}

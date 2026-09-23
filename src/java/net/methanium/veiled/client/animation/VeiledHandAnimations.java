package net.methanium.veiled.client.animation;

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
import net.methanium.veiled.client.ClientHandState;
import net.methanium.veiled.game.meeting.HandState;

public final class VeiledHandAnimations {
    private static final Identifier LAYER_ID = Veiled.id("hand_animation");
    private static final Identifier RAISE_LEFT_HAND = Veiled.id("raise_left_hand");
    private static final Identifier LEFT_HAND_UP = Veiled.id("left_hand_up");
    private static final Identifier LOWER_LEFT_HAND = Veiled.id("lower_left_hand");
    private static final Identifier RAISE_RIGHT_HAND = Veiled.id("raise_right_hand");
    private static final Identifier RIGHT_HAND_UP = Veiled.id("right_hand_up");
    private static final Identifier LOWER_RIGHT_HAND = Veiled.id("lower_right_hand");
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
            HandState desired = ClientHandState.get(playerId);
            HumanoidArm mainArm = player.getMainArm();
            AppliedState previous = APPLIED.get(playerId);
            if (previous == null) {
                applyInitialState(player, desired, mainArm);
            } else if (previous.state() != desired) {
                applyTransition(player, desired, mainArm);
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
        else controller.stop();
    }

    private static void applyTransition(
        AbstractClientPlayer player,
        HandState state,
        HumanoidArm mainArm
    ) {
        PlayerAnimationController controller = controller(player);
        if (controller == null) return;
        if (mainArm == HumanoidArm.LEFT) {
            controller.triggerAnimation(state == HandState.UP ? RAISE_LEFT_HAND : LOWER_LEFT_HAND);
        } else {
            controller.triggerAnimation(state == HandState.UP ? RAISE_RIGHT_HAND : LOWER_RIGHT_HAND);
        }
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

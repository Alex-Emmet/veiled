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
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.ClientHandState;
import net.methanium.veiled.game.meeting.HandState;

public final class VeiledHandAnimations {
    private static final Identifier LAYER_ID = Veiled.id("hand_animation");
    private static final Identifier RAISE_HAND = Veiled.id("raise_hand");
    private static final Identifier HAND_UP = Veiled.id("hand_up");
    private static final Identifier LOWER_HAND = Veiled.id("lower_hand");
    private static final Map<UUID, HandState> APPLIED = new HashMap<>();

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
                        .setShowRightArm(true)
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
            HandState previous = APPLIED.get(playerId);
            if (previous == null) applyInitialState(player, desired);
            else if (previous != desired) applyTransition(player, desired);
            APPLIED.put(playerId, desired);
        }
        APPLIED.keySet().removeIf(id -> !visiblePlayers.contains(id));
    }

    private static void applyInitialState(AbstractClientPlayer player, HandState state) {
        PlayerAnimationController controller = controller(player);
        if (controller == null) return;
        if (state == HandState.UP) controller.triggerAnimation(HAND_UP);
        else controller.stop();
    }

    private static void applyTransition(AbstractClientPlayer player, HandState state) {
        PlayerAnimationController controller = controller(player);
        if (controller == null) return;
        controller.triggerAnimation(state == HandState.UP ? RAISE_HAND : LOWER_HAND);
    }

    private static PlayerAnimationController controller(AbstractClientPlayer player) {
        var layer = PlayerAnimationAccess.getPlayerAnimationLayer(player, LAYER_ID);
        return layer instanceof PlayerAnimationController animationController
            ? animationController
            : null;
    }

    public static void clear() { APPLIED.clear(); }
}

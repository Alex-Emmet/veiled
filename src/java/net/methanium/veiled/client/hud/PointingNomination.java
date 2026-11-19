package net.methanium.veiled.client.hud;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.*;

import java.util.UUID;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.network.payload.gameplay.meeting.ToggleHandPayload;

public final class PointingNomination {
    private static final double TARGET_RANGE = 32;
    private static UUID target;
    private static boolean suppressAttackUntilRelease;

    private PointingNomination() {}

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!client.options.keyAttack.isDown()) suppressAttackUntilRelease = false;
            target = findTarget(client);
        });
    }

    public static Component actionBarPrompt() {
        return active(Minecraft.getInstance()) && canNominate(target)
            ? Component.translatable("hud.veiled.nominate") : null;
    }

    public static boolean active(Minecraft client) {
        var view = ClientGameState.view();
        return client.player != null && client.gui.screen() == null && view != null
            && ClientHandState.get(client.player.getUUID()) == HandState.POINTING
            && view.phase() == MatchPhase.MEETING && view.meeting().state() == MeetingState.DISCUSSION;
    }

    private static UUID findTarget(Minecraft client) {
        if (!active(client) || client.level == null) return null;
        var view = ClientGameState.view();

        Vec3 start = client.player.getEyePosition();
        Vec3 end = start.add(client.player.getViewVector(1).scale(TARGET_RANGE));
        // Stop at solid blocks, but allow targeting across the meeting table beyond attack reach.
        end = client.level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE, client.player)).getLocation();
        double nearest = start.distanceToSqr(end);
        UUID lookedAt = null;
        for (var player : client.level.players()) {
            if (player == client.player || player.isSpectator()) continue;
            var hit = player.getBoundingBox().inflate(player.getPickRadius()).clip(start, end);
            if (hit.isEmpty()) continue;
            double distance = start.distanceToSqr(hit.get());
            if (distance < nearest) {
                nearest = distance;
                lookedAt = player.getUUID();
            }
        }
        if (lookedAt == null) return null;
        for (var player : view.players()) {
            if (player.id().equals(lookedAt)) return lookedAt;
        }
        return null;
    }

    private static boolean canNominate(UUID playerId) {
        var view = ClientGameState.view();
        if (playerId == null || view == null || !view.nomination().available()
                || view.meeting().boardOccupants().contains(playerId)
                || view.nomination().blockedTargets().contains(playerId)) return false;
        for (var player : view.players()) {
            if (player.id().equals(playerId)) {
                var spec = view.nomination().targetSpec();
                return spec == null || spec.life().allows(player.alive())
                    && (spec.allowSelf() || !playerId.equals(view.selfId()))
                    && !spec.excludedPlayers().contains(playerId);
            }
        }
        return false;
    }

    public static boolean highlighted(Entity entity) {
        return target != null && target.equals(entity.getUUID()) && active(Minecraft.getInstance());
    }

    public static int highlightColor(Entity entity) {
        return canNominate(entity.getUUID()) ? 0xFFFFFF : 0xFF0000;
    }

    public static boolean interceptAttack(Minecraft client) {
        if (!active(client)) return suppressAttackUntilRelease;
        suppressAttackUntilRelease = true;
        UUID nominee = findTarget(client);
        if (canNominate(nominee)) {
            VeiledClientActions.nominate(nominee);
            ClientPlayNetworking.send(new ToggleHandPayload(HandState.POINTING));
            ClientHandState.set(client.player.getUUID(), HandState.DOWN);
            target = null;
        }
        return true;
    }

    public static boolean suppressAttack(Minecraft client) {
        return active(client) || suppressAttackUntilRelease;
    }

    public static void clear() {
        target = null;
        suppressAttackUntilRelease = false;
    }
}

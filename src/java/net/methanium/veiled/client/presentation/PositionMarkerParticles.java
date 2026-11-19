package net.methanium.veiled.client.presentation;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.*;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.position.PositionKind;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;

public final class PositionMarkerParticles {
    private static int tick;
    private static double visibilityDistance;

    private PositionMarkerParticles() {}

    public static void register() {
        visibilityDistance = net.methanium.veiled.config.persistence.ConfigStore.loadNavigationSettings().visibilityDistance();
        ClientTickEvents.END_CLIENT_TICK.register(PositionMarkerParticles::onTick);
    }

    private static void onTick(Minecraft minecraft) {
        if (++tick % 5 != 0 || minecraft.player == null || minecraft.level == null) return;
        var context = ClientSpatialState.context();
        if (context == null && ClientSpatialState.sequence() > 0) return;
        var guidance = ClientSpatialState.target();
        if (context != null && context.kind() != net.methanium.veiled.spatial.SpatialContextKind.MATCH) {
            if (guidance != null && context.dimension().equals(minecraft.level.dimension().identifier().toString())) {
                var target = guidance.destination();
                circle(minecraft, target.anchor().x(), target.anchor().y(), target.anchor().z(), target.horizontalRadius(), CircleMarkerParticles.POSITION_POINTS);
            }
            return;
        }
        var view = ClientGameState.view();
        if (view == null || view.requiredPosition() == null) return;
        var target = view.requiredPosition();
        if (!GuidanceParticles.active(target.kind(), view.phase())) return;
        boolean movementArea = target.kind() == PositionKind.FREE;
        if (movementArea && view.phase() != MatchPhase.MEETING) return;
        if (!minecraft.level.dimension().identifier().toString().equals(target.levelId())) return;
        int points = movementArea ? CircleMarkerParticles.playAreaPoints(target.radius()) : CircleMarkerParticles.POSITION_POINTS;
        circle(minecraft, target.x(), target.y(), target.z(), target.radius(), points);
    }

    private static void circle(Minecraft minecraft, double centerX, double y, double centerZ, double radius, int points) {
        CircleMarkerParticles.forEach(centerX, centerZ, radius, points, (x, z) -> {
            if (GuidanceParticles.visible(x, z, minecraft.player.getX(), minecraft.player.getZ(), visibilityDistance))
                minecraft.level.addParticle(ParticleTypes.END_ROD, x, y + 0.1, z, 0, 0, 0);
        });
    }
}

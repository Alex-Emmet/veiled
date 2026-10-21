package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.map.PositionKind;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;

public final class PositionMarkerParticles {
    private static int tick;
    private static double visibilityDistance;

    private PositionMarkerParticles() {}

    public static void register() {
        visibilityDistance = net.methanium.veiled.config.ConfigStore.loadNavigationSettings().visibilityDistance();
        ClientTickEvents.END_CLIENT_TICK.register(PositionMarkerParticles::onTick);
    }

    private static void onTick(Minecraft minecraft) {
        if (++tick % 5 != 0 || minecraft.player == null || minecraft.level == null) return;
        var view = ClientGameState.view();
        if (view == null || view.requiredPosition() == null) return;
        var target = view.requiredPosition();
        if (!GuidanceParticles.active(target.kind(), view.phase())) return;
        boolean movementArea = target.kind() == PositionKind.FREE;
        if (movementArea && view.phase() != MatchPhase.MEETING) return;
        if (!minecraft.level.dimension().identifier().toString().equals(target.levelId())) return;
        int points = movementArea ? CircleMarkerParticles.playAreaPoints(target.radius()) : CircleMarkerParticles.POSITION_POINTS;
        for (int index = 0; index < points; index++) {
            double angle = Math.PI * 2.0 * index / points;
            double x = target.x() + Math.cos(angle) * target.radius();
            double z = target.z() + Math.sin(angle) * target.radius();
            if (!GuidanceParticles.visible(x, z, minecraft.player.getX(), minecraft.player.getZ(), visibilityDistance)) continue;
            minecraft.level.addParticle(ParticleTypes.END_ROD, x, target.y() + 0.1, z, 0, 0, 0);
        }
    }
}

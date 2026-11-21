package net.methanium.veiled.client.presentation;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;

public final class PositionMarkerParticles {
    private static int tick;
    private static double visibilityDistance;

    private PositionMarkerParticles() {}

    public static void register() {
        visibilityDistance = ConfigStore.loadNavigationSettings().visibilityDistance();
        ClientTickEvents.END_CLIENT_TICK.register(PositionMarkerParticles::onTick);
    }

    private static void onTick(Minecraft minecraft) {
        tick++;
        var context = ClientSpatialState.context();
        var dimension = minecraft.level == null ? null : minecraft.level.dimension().identifier().toString();
        if (tick % 5 != 0 || minecraft.player == null || minecraft.level == null) return;
        var guidance = ClientSpatialState.target();
        if (context == null || guidance == null || !context.dimension().equals(dimension)) return;
        var target = guidance.destination();
        if (target.contains(minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ())) return;
        var anchor = target.anchor();
        CircleMarkerParticles.forEach(anchor.x(), anchor.z(), target.horizontalRadius(), CircleMarkerParticles.POSITION_POINTS, (x, z) -> {
            if (GuidanceParticles.visible(x, z, minecraft.player.getX(), minecraft.player.getZ(), visibilityDistance))
                minecraft.level.addParticle(ParticleTypes.END_ROD, x, anchor.y() + 0.1, z, 0, 0, 0);
        });
    }
}

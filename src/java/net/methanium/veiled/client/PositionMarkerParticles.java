package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.map.PositionKind;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;

public final class PositionMarkerParticles {
    private static int tick;

    private PositionMarkerParticles() {}

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(PositionMarkerParticles::onTick);
    }

    private static void onTick(Minecraft minecraft) {
        if (++tick % 5 != 0 || minecraft.player == null || minecraft.level == null) return;
        var view = ClientGameState.view();
        if (view == null || view.requiredPosition() == null
                || view.requiredPosition().kind() == PositionKind.FREE) return;
        var target = view.requiredPosition();
        if (!minecraft.level.dimension().identifier().toString().equals(target.levelId())) return;
        for (int index = 0; index < 32; index++) {
            double angle = Math.PI * 2.0 * index / 32;
            minecraft.level.addParticle(ParticleTypes.END_ROD,
                target.x() + Math.cos(angle) * target.radius(), target.y() + 0.1,
                target.z() + Math.sin(angle) * target.radius(), 0, 0, 0);
        }
    }
}

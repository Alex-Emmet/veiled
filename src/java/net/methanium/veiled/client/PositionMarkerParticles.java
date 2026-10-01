package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.game.MatchPhase;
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
        if (view == null || view.requiredPosition() == null) return;
        var target = view.requiredPosition();
        boolean movementArea = target.kind() == PositionKind.FREE;
        if (movementArea && view.phase() != MatchPhase.MEETING) return;
        if (!minecraft.level.dimension().identifier().toString().equals(target.levelId())) return;
        CircleMarkerParticles.emit(minecraft.level, target.x(), target.y() + 0.1,
            target.z(), target.radius(), movementArea
                ? CircleMarkerParticles.playAreaPoints(target.radius())
                : CircleMarkerParticles.POSITION_POINTS, ParticleTypes.END_ROD);
    }
}

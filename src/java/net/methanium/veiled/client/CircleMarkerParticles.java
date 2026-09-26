package net.methanium.veiled.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;

public final class CircleMarkerParticles {
    public static final int POINTS = 32;

    private CircleMarkerParticles() {}

    public static void emit(ClientLevel level, double centerX, double y,
            double centerZ, double radius, ParticleOptions particle) {
        for (int index = 0; index < POINTS; index++) {
            double angle = Math.PI * 2.0 * index / POINTS;
            double x = centerX + Math.cos(angle) * radius;
            double z = centerZ + Math.sin(angle) * radius;
            level.addParticle(particle, x, y, z, 0.0, 0.0, 0.0);
        }
    }
}

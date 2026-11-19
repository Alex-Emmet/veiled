package net.methanium.veiled.client.presentation;

import net.methanium.veiled.client.*;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;

public final class CircleMarkerParticles {
    public static final int POSITION_POINTS = 32;
    private static final int MAX_PLAY_AREA_POINTS = 512;

    private CircleMarkerParticles() {}

    public static void emit(ClientLevel level, double centerX, double y,
            double centerZ, double radius, int points, ParticleOptions particle) {
        forEach(centerX, centerZ, radius, points,
            (x, z) -> level.addParticle(particle, x, y, z, 0.0, 0.0, 0.0));
    }

    @FunctionalInterface
    interface PointConsumer { void accept(double x, double z); }

    static void forEach(double centerX, double centerZ, double radius, int points, PointConsumer consumer) {
        for (int index = 0; index < points; index++) {
            double angle = Math.PI * 2.0 * index / points;
            consumer.accept(centerX + Math.cos(angle) * radius, centerZ + Math.sin(angle) * radius);
        }
    }

    public static int playAreaPoints(double radius) {
        return Math.min(MAX_PLAY_AREA_POINTS,
            Math.max(POSITION_POINTS, (int) Math.ceil(Math.PI * 2.0 * radius)));
    }
}

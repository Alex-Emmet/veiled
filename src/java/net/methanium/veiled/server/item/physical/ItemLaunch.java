package net.methanium.veiled.server.item.physical;

import net.methanium.veiled.server.item.*;

import java.util.Objects;

import net.methanium.veiled.item.ItemThrowTuning;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public record ItemLaunch(Vec3 velocity) {
    public ItemLaunch {
        Objects.requireNonNull(velocity);
        if (!Double.isFinite(velocity.x) || !Double.isFinite(velocity.y) || !Double.isFinite(velocity.z))
            throw new IllegalArgumentException("Invalid item launch velocity");
    }

    public static ItemLaunch ordinary(ServerPlayer player) {
        return new ItemLaunch(player.getViewVector(1.0F).scale(0.2).add(0, 0.1, 0));
    }

    public static ItemLaunch charged(ServerPlayer player, int stage) {
        int bounded = Math.max(1, Math.min(ItemThrowTuning.MAX_STAGES, stage));
        return new ItemLaunch(player.getViewVector(1.0F).scale(0.3 * bounded).add(0, 0.1 * bounded, 0));
    }
}

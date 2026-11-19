package net.methanium.veiled.server.connection;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.server.*;

import net.minecraft.server.level.ServerPlayer;

public final class PlayerSafetyPolicy {
    private PlayerSafetyPolicy() {}

    public static void enforce(ServerPlayer player) {
        applyProtection(player);
    }

    public static void initializeNewMatch(ServerPlayer player) {
        InventoryPolicy.clear(player);
        applyProtection(player);
    }

    public static void applyProtection(ServerPlayer player) {
        player.setPermanentlyInvulnerable(true);

        if (player.getHealth() < player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }

        var food = player.getFoodData();
        food.setFoodLevel(20);
        food.setSaturation(5.0F);
    }

    public static void release(ServerPlayer player) {
        player.setPermanentlyInvulnerable(false);
    }
}

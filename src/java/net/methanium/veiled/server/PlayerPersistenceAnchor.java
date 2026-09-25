package net.methanium.veiled.server;

import net.methanium.veiled.world.WorldLocation;
import net.methanium.veiled.map.PositionRegion;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/** Permanent destination used when repairing player saves from disposable levels. */
public record PlayerPersistenceAnchor(ResourceKey<Level> dimension, PositionRegion position) {
    public static PlayerPersistenceAnchor from(WorldLocation location) {
        return new PlayerPersistenceAnchor(location.level().dimension(), location.position());
    }

    public static void evacuate(ServerPlayer player, WorldLocation lobby) {
        if (player.level() == lobby.level()) return;
        MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
        if (player.level() != lobby.level()) {
            throw new IllegalStateException("Player was not moved to the permanent lobby");
        }
    }
}

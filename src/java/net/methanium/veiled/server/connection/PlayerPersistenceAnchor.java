package net.methanium.veiled.server.connection;

import net.methanium.veiled.server.*;

import java.util.Optional;

import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Permanent destination used when repairing player saves from disposable levels. */
public record PlayerPersistenceAnchor(ResourceKey<Level> dimension, PositionRegion position) {
    public static PlayerPersistenceAnchor from(WorldLocation location) {
        return new PlayerPersistenceAnchor(location.level().dimension(), location.position());
    }

    public static PlayerPersistenceAnchor fallback(MinecraftServer server) {
        ServerLevel level = server.overworld();
        BlockPos spawn = level.getRespawnData().pos();
        return new PlayerPersistenceAnchor(level.dimension(), new PositionRegion(
            spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, 0.0F, 0.0F, 1.0));
    }

    public ServerPlayer.SavedPosition savedPosition() {
        return new ServerPlayer.SavedPosition(
            Optional.of(dimension),
            Optional.of(new Vec3(position.x(), position.y(), position.z())),
            Optional.of(new Vec2(position.yaw(), position.pitch())));
    }

    public void writeTo(ValueOutput output) {
        output.store(ServerPlayer.SavedPosition.MAP_CODEC, savedPosition());
    }

    public static void evacuate(ServerPlayer player, WorldLocation lobby) {
        if (player.level() == lobby.level()) return;
        MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
        if (player.level() != lobby.level()) {
            throw new IllegalStateException("Player was not moved to the permanent lobby");
        }
    }
}

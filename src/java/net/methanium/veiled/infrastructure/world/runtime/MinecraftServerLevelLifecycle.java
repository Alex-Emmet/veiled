package net.methanium.veiled.infrastructure.world.runtime;

import java.util.List;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.methanium.veiled.mixin.persistence.MinecraftServerWorldAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.LevelStorageSource;

/**
 * Minecraft-version-sensitive adapter for attaching and removing runtime ServerLevel instances.
 * No game, map, or role code should mutate MinecraftServer's level registry directly.
 * Changes to ServerLevel construction or MinecraftServer level registration belong here.
 */
public final class MinecraftServerLevelLifecycle implements ServerLevelLifecycle {
    private final MinecraftServer server;

    public MinecraftServerLevelLifecycle(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public ServerLevel attach(LevelStorageSource.LevelStorageAccess storage, ResourceKey<Level> key, LevelStem stem) {
        requireServerThread();
        if (key.equals(Level.OVERWORLD)) throw new IllegalStateException("Cannot dynamically attach the primary level");
        if (server.getLevel(key) != null) throw new IllegalStateException("Level already attached: " + key.identifier());
        net.methanium.veiled.Veiled.LOGGER.info("Attaching Veiled runtime level {}", key.identifier());
        ServerLevel level = new ServerLevel(server, net.minecraft.util.Util.backgroundExecutor(), storage,
            new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData()), key, stem,
            server.getWorldData().isDebugWorld(), server.getWorldGenSettings().options().seed(), List.of(), false);
        level.getWorldBorder();
        ((MinecraftServerWorldAccess) server).veiled$levels().put(key, level);
        net.methanium.veiled.Veiled.LOGGER.debug(
            "[WORLD] Attached runtime {}. server.getLevel={} levelKeys={} allLevels={}",
            key.identifier(), server.getLevel(key) == level, server.levelKeys().contains(key),
            java.util.stream.StreamSupport.stream(server.getAllLevels().spliterator(), false)
                .anyMatch(candidate -> candidate == level));
        try {
            verifyAttached(key, level);
            server.getPlayerList().addWorldborderListener(level);
            ServerLevelEvents.LOAD.invoker().onLevelLoad(server, level);
        } catch (RuntimeException | Error failure) {
            ((MinecraftServerWorldAccess) server).veiled$levels().remove(key, level);
            try { close(level); }
            catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
        net.methanium.veiled.Veiled.LOGGER.info("Attached Veiled runtime level {}", key.identifier());
        return level;
    }

    @Override
    public void unregister(ResourceKey<Level> key, ServerLevel level) {
        requireServerThread();
        if (key.equals(Level.OVERWORLD) || level.dimension().equals(Level.OVERWORLD) || level == server.overworld())
            throw new IllegalStateException("Primary level belongs to server lifecycle");
        if (!level.players().isEmpty()) throw new IllegalStateException("Cannot detach level containing players");
        if (server.getLevel(key) != level) throw new IllegalStateException("Level was not registered: " + key.identifier());
        net.methanium.veiled.Veiled.LOGGER.info("Unregistering Veiled runtime level {}", key.identifier());
        net.methanium.veiled.Veiled.LOGGER.debug("[WORLD] Detaching runtime {} occupants={}",
            key.identifier(), level.players().stream().map(player -> player.getUUID().toString()).toList());
        ServerLevelEvents.UNLOAD.invoker().onLevelUnload(server, level);
        if (!((MinecraftServerWorldAccess) server).veiled$levels().remove(key, level)) {
            throw new IllegalStateException("Level was not registered: " + key.identifier());
        }
        for (ServerLevel candidate : server.getAllLevels()) {
            if (candidate == level) throw new IllegalStateException("Detached level remains registered: " + key.identifier());
        }
        net.methanium.veiled.Veiled.LOGGER.info("Unregistered Veiled runtime level {}", key.identifier());
    }

    @Override
    public void close(ServerLevel level) {
        requireServerThread();
        if (level.dimension().equals(Level.OVERWORLD) || level == server.overworld())
            throw new IllegalStateException("Cannot close the server-owned primary level");
        try {
            level.close();
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("Could not close dynamic level", exception);
        }
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Level lifecycle must run on the server thread");
    }

    private void verifyAttached(ResourceKey<Level> key, ServerLevel level) {
        if (server.getLevel(key) != level || !server.levelKeys().contains(key)) {
            throw new IllegalStateException("Runtime level was not registered: " + key.identifier());
        }
        for (ServerLevel candidate : server.getAllLevels()) {
            if (candidate == level) return;
        }
        throw new IllegalStateException("Runtime level is absent from server iteration: " + key.identifier());
    }
}

package net.methanium.veiled.world;

import java.util.List;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.methanium.veiled.mixin.MinecraftServerWorldAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.LevelStorageSource;

public final class MinecraftServerLevelLifecycle implements ServerLevelLifecycle {
    private final MinecraftServer server;

    public MinecraftServerLevelLifecycle(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public ServerLevel attach(LevelStorageSource.LevelStorageAccess storage, ResourceKey<Level> key, LevelStem stem) {
        requireServerThread();
        if (server.getLevel(key) != null) throw new IllegalStateException("Level already attached: " + key.identifier());
        ServerLevel level = new ServerLevel(server, server, storage,
            new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData()), key, stem,
            server.getWorldData().isDebugWorld(), server.getWorldGenSettings().options().seed(), List.of(), false);
        ((MinecraftServerWorldAccess) server).veiled$levels().put(key, level);
        ServerLevelEvents.LOAD.invoker().onLevelLoad(server, level);
        return level;
    }

    @Override
    public void unregister(ResourceKey<Level> key, ServerLevel level) {
        requireServerThread();
        if (!level.players().isEmpty()) throw new IllegalStateException("Cannot detach level containing players");
        ServerLevelEvents.UNLOAD.invoker().onLevelUnload(server, level);
        boolean removed = ((MinecraftServerWorldAccess) server).veiled$levels().remove(key, level);
        if (!removed) throw new IllegalStateException("Level was not registered: " + key.identifier());
    }

    @Override
    public void close(ServerLevel level) {
        requireServerThread();
        try {
            level.close();
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("Could not close dynamic level", exception);
        }
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Level lifecycle must run on the server thread");
    }
}

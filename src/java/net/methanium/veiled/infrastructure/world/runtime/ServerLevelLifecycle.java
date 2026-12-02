package net.methanium.veiled.infrastructure.world.runtime;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelStorageSource;

public interface ServerLevelLifecycle {
    ServerLevel attach(LevelStorageSource.LevelStorageAccess storage, ResourceKey<Level> key, LevelStem stem);
    void notifyLoaded(ServerLevel level);
    void unregister(ResourceKey<Level> key, ServerLevel level);
    void close(ServerLevel level);
}

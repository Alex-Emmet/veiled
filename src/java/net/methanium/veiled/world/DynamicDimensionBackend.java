package net.methanium.veiled.world;

import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ServerLevel;

public interface DynamicDimensionBackend {
    CompletableFuture<ServerLevel> cloneWorld(String sourceId, String targetId);
    CompletableFuture<Void> saveWorld(String id);
    CompletableFuture<Void> deleteWorld(String id);
    CompletableFuture<Void> replaceWorld(String targetId, String sourceId);
    WorldState state(String id);
}

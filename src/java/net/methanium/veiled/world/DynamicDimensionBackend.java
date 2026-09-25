package net.methanium.veiled.world;

import net.minecraft.server.level.ServerLevel;

public interface DynamicDimensionBackend {
    ServerLevel cloneWorld(WorldSource source, String targetId);
    void saveWorld(String id);
    void deleteWorld(String id);
    void publishTemplateRevision(String templateId, long revision, String sourceRuntimeId);
    void deleteTemplateRevision(String templateId, long revision);
    WorldState templateState(String id, long revision);
}

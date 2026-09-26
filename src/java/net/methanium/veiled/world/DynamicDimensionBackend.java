package net.methanium.veiled.world;

import net.minecraft.server.level.ServerLevel;
import java.util.Set;

public interface DynamicDimensionBackend {
    ServerLevel cloneWorld(WorldSource source, String targetId);
    void saveWorld(String id);
    void deleteWorld(String id);
    void publishTemplateRevision(String templateId, long revision, String sourceRuntimeId);
    void deleteTemplateRevision(String templateId, long revision);
    Set<Long> templateRevisions(String templateId);
    WorldState templateState(String id, long revision);
}

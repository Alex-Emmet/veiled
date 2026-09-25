package net.methanium.veiled.world;

import net.minecraft.server.level.ServerLevel;

public interface DynamicDimensionBackend {
    ServerLevel cloneWorld(String sourceId, String targetId);
    void saveWorld(String id);
    void deleteWorld(String id);
    void publishTemplateRevision(String templateId, long revision, String sourceRuntimeId);
    void deleteTemplateRevision(String templateId, long revision);
    WorldState state(String id);
    default WorldState state(String id, long revision) { return state(id); }
    default ServerLevel cloneWorld(WorldSource source, String targetId) {
        return cloneWorld(source instanceof WorldSource.Template template ? template.templateId()
            : ((WorldSource.ExistingLevel) source).levelId(), targetId);
    }
}

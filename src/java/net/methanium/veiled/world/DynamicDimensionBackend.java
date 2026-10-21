package net.methanium.veiled.world;

import net.minecraft.server.level.ServerLevel;
import java.util.Set;

public interface DynamicDimensionBackend {
    default void shutdown() {}
    default void cancelClone(String runtimeId) {}
    default DynamicWorldDiagnostics diagnostics() {
        return new DynamicWorldDiagnostics(0, 0, 0, 0, 0, java.util.List.of());
    }
    ServerLevel cloneWorld(WorldSource source, String targetId);
    default java.util.concurrent.CompletableFuture<ServerLevel> cloneWorldAsync(WorldSource source, String targetId) {
        return java.util.concurrent.CompletableFuture.completedFuture(cloneWorld(source, targetId));
    }
    void saveWorld(String id);
    void deleteWorld(String id);
    default void rollbackClone(String runtimeId) { deleteWorld(runtimeId); }
    default boolean hasMatchTemplate(String templateId, long revision) { return false; }
    default java.util.concurrent.CompletableFuture<Void> publishMatchTemplateAsync(String templateId, long revision, String sourceRuntimeId) {
        return java.util.concurrent.CompletableFuture.failedFuture(new UnsupportedOperationException("Match variants are unavailable"));
    }
    void publishTemplateRevision(String templateId, long revision, String sourceRuntimeId);
    default java.util.concurrent.CompletableFuture<Void> publishTemplateRevisionAsync(String templateId, long revision, String sourceRuntimeId) {
        publishTemplateRevision(templateId, revision, sourceRuntimeId);
        return java.util.concurrent.CompletableFuture.completedFuture(null);
    }
    void deleteTemplateRevision(String templateId, long revision);
    Set<Long> templateRevisions(String templateId);
    WorldState templateState(String id, long revision);
    default WorldState templateState(String id, long revision, boolean allowLegacyEditor) { return templateState(id, revision); }
}

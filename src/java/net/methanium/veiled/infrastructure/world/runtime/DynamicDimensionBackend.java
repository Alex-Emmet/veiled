package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.infrastructure.world.storage.IoProgress;

import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;

import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.WorldState;

import net.minecraft.server.level.ServerLevel;
import java.util.Set;

public interface DynamicDimensionBackend {
    default void tick() {}
    default void tick(WorldWorkBudget budget) { tick(); }
    default void shutdown() {}
    default void beginShutdown() {}
    default DrainOutcome finishShutdown(ShutdownDeadline deadline) { return DrainOutcome.settled("dimension backend"); }
    default void cancelClone(String runtimeId) {}
    default DynamicWorldDiagnostics diagnostics() {
        return new DynamicWorldDiagnostics(0, 0, 0, 0, 0, java.util.List.of());
    }
    ServerLevel cloneWorld(WorldSource source, String targetId);
    default java.util.concurrent.CompletableFuture<ServerLevel> cloneWorldAsync(WorldSource source, String targetId) {
        return java.util.concurrent.CompletableFuture.completedFuture(cloneWorld(source, targetId));
    }
    default java.util.concurrent.CompletableFuture<ServerLevel> cloneWorldAsync(WorldSource source, String targetId,
            java.util.function.Consumer<IoProgress> progress) {
        return cloneWorldAsync(source, targetId);
    }
    record CloneWork(java.util.concurrent.CompletableFuture<ServerLevel> result,
            java.util.concurrent.CompletableFuture<Void> quiesced,
            java.util.concurrent.CompletableFuture<Void> settled) {}
    default CloneWork cloneWorldOwned(WorldSource source, String id, java.util.function.Consumer<IoProgress> progress) {
        var result = cloneWorldAsync(source, id, progress);
        var settled = result.handle((level, failure) -> (Void) null);
        return new CloneWork(result, settled, settled);
    }
    final class RetryableRetirementFailure extends RuntimeException {
        public RetryableRetirementFailure(String message, Throwable cause) { super(message, cause); }
    }

    enum RetirementStage { SOURCE_SNAPSHOT, PREPARING_FLUSH, ATTACHED, UNREGISTERED, STORAGE }

    default RetirementStage retirementStage(String id) { return RetirementStage.ATTACHED; }
    boolean ownsRuntime(String id, ServerLevel level);
    void saveWorld(String id);
    void deleteWorld(String id);
    default boolean advanceDeleteWorld(String id) {
        deleteWorld(id);
        return true;
    }
    default boolean advanceDeleteWorld(String id, WorldWorkBudget budget) { return advanceDeleteWorld(id); }
    default void rollbackClone(String runtimeId, ServerLevel level) { deleteWorld(runtimeId); }
    default java.util.concurrent.CompletableFuture<Void> rollbackCloneTracked(String runtimeId, ServerLevel level) {
        rollbackClone(runtimeId, level);
        return java.util.concurrent.CompletableFuture.completedFuture(null);
    }
    default boolean hasMatchTemplate(String templateId, long revision) { return false; }
    default java.util.concurrent.CompletableFuture<Void> publishMatchTemplateAsync(String templateId, long revision, String sourceRuntimeId) {
        return java.util.concurrent.CompletableFuture.failedFuture(new UnsupportedOperationException("Match variants are unavailable"));
    }
    void publishTemplateRevision(String templateId, long revision, String sourceRuntimeId);
    default java.util.concurrent.CompletableFuture<Void> publishTemplateRevisionAsync(String templateId, long revision, String sourceRuntimeId) {
        publishTemplateRevision(templateId, revision, sourceRuntimeId);
        return java.util.concurrent.CompletableFuture.completedFuture(null);
    }
    default java.util.concurrent.CompletableFuture<Void> publishTemplateRevisionAsync(String templateId, long revision, String sourceRuntimeId,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        return publishTemplateRevisionAsync(templateId, revision, sourceRuntimeId);
    }
    default java.util.concurrent.CompletableFuture<Void> stageTemplateRevisionAsync(String templateId, long revision,
            String sourceRuntimeId, net.methanium.veiled.infrastructure.world.template.WorldTemplateStore staging,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        return stageTemplateRevisionAsync(templateId, revision, sourceRuntimeId, staging, progress,
            new net.methanium.veiled.infrastructure.world.storage.IoCancellation());
    }
    default java.util.concurrent.CompletableFuture<Void> stageTemplateRevisionAsync(String templateId, long revision,
            String sourceRuntimeId, net.methanium.veiled.infrastructure.world.template.WorldTemplateStore staging,
            net.methanium.veiled.map.publication.PublicationProgress progress,
            net.methanium.veiled.infrastructure.world.storage.IoCancellation cancellation) {
        return java.util.concurrent.CompletableFuture.failedFuture(new UnsupportedOperationException("World snapshot staging is unavailable"));
    }
    void deleteTemplateRevision(String templateId, long revision);
    Set<Long> templateRevisions(String templateId);
    WorldState templateState(String id, long revision);
    default WorldState templateState(String id, long revision, boolean allowLegacyEditor) { return templateState(id, revision); }
    default java.util.concurrent.CompletableFuture<WorldState> templateStateAsync(String id, long revision, boolean allowLegacyEditor) {
        return java.util.concurrent.CompletableFuture.completedFuture(templateState(id, revision, allowLegacyEditor));
    }
    default void invalidateTemplateAvailability() {}
}

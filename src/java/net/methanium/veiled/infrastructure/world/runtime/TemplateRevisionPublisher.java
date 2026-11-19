package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

import net.methanium.veiled.Veiled;
import net.minecraft.server.MinecraftServer;

final class TemplateRevisionPublisher {
    private final MinecraftServer server;
    private final RuntimeLevelRegistry runtimes;
    private final WorldTemplateStore templates;
    private final WorldTemplateStore matchTemplates;
    private final WorldIoExecutor io;

    TemplateRevisionPublisher(MinecraftServer server, RuntimeLevelRegistry runtimes, WorldTemplateStore templates,
            WorldTemplateStore matchTemplates, WorldIoExecutor io) {
        this.server = server;
        this.runtimes = runtimes;
        this.templates = templates;
        this.matchTemplates = matchTemplates;
        this.io = io;
    }

    void publishTemplateRevision(String targetId, long revision, String sourceId) {
        try {
            RuntimeServerThread.require(server);
            RuntimeLevelRegistry.RuntimeLevel source = runtimes.requireRuntime(sourceId);
            runtimes.saveWorld(sourceId);
            templates.publish(targetId, revision,
                source.storage().getDimensionPath(source.key()), source.stemSourceId());
        } catch (Throwable failure) {
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    void deleteTemplateRevision(String templateId, long revision) {
        templates.delete(templateId, revision);
        matchTemplates.delete(templateId, revision);
    }

    boolean hasMatchTemplate(String id, long revision) { return matchTemplates.exists(id, revision); }
    CompletableFuture<Void> publishMatchTemplateAsync(String id, long revision, String source) {
        return publishTemplateRevisionAsync(id, revision, source, matchTemplates, net.methanium.veiled.map.publication.PublicationProgress.NONE);
    }

    CompletableFuture<Void> publishTemplateRevisionAsync(String targetId, long revision, String sourceId) {
        return publishTemplateRevisionAsync(targetId, revision, sourceId, templates, net.methanium.veiled.map.publication.PublicationProgress.NONE);
    }
    CompletableFuture<Void> publishTemplateRevisionAsync(String targetId, long revision, String sourceId,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        return publishTemplateRevisionAsync(targetId, revision, sourceId, templates, progress);
    }
    private CompletableFuture<Void> publishTemplateRevisionAsync(String targetId, long revision, String sourceId, WorldTemplateStore destination,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        RuntimeServerThread.require(server);
        RuntimeLevelRegistry.RuntimeLevel source = runtimes.requireRuntime(sourceId);
        if (runtimes.hasSourceSnapshot(source.level())) throw new IllegalStateException("Runtime is already being copied: " + sourceId);
        long flushStart = System.nanoTime();
        progress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.SAVING_WORLD);
        runtimes.holdSourceSnapshot(source.level());
        try {
            source.storage().saveDataTag(server.getWorldData());
            Path dimension = source.storage().getDimensionPath(source.key());
            String stemSourceId = source.stemSourceId();
            Veiled.LOGGER.info("Template {} world flushing completed in {} ms", targetId, (System.nanoTime() - flushStart) / 1_000_000.0);
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.record(
                net.methanium.veiled.debug.performance.PerformanceStage.TEMPLATE_FLUSH, System.nanoTime() - flushStart);
            progress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.COPYING_WORLD);
            var copy = io.<Void>submitTimed(net.methanium.veiled.debug.performance.PerformanceStage.TEMPLATE_COPY, () -> {
                long start = System.nanoTime();
                long timeout = java.time.Duration.ofMinutes(10).toNanos();
                destination.publish(targetId, revision, dimension, stemSourceId,
                    () -> Thread.currentThread().isInterrupted() || System.nanoTime() - start > timeout);
                Veiled.LOGGER.info("Template {} copying completed in {} ms", targetId, (System.nanoTime() - start) / 1_000_000.0);
                return null;
            });
            return copy.workerFinished().thenCompose(ignored -> copy.completion())
                .whenCompleteAsync((ignored, failure) -> runtimes.releaseSourceSnapshot(source.level()), server).copy();
        } catch (RuntimeException | Error failure) {
            runtimes.releaseSourceSnapshot(source.level());
            throw failure;
        }
    }

    java.util.Set<Long> templateRevisions(String templateId) {
        return templates.revisions(templateId);
    }

}

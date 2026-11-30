package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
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
    CompletableFuture<Void> publishTemplateRevisionAsync(String targetId, long revision, String sourceId, WorldTemplateStore destination,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        RuntimeServerThread.require(server);
        RuntimeLevelRegistry.RuntimeLevel source = runtimes.requireRuntime(sourceId);
        if (runtimes.hasSourceSnapshot(source.level())) throw new IllegalStateException("Runtime is already being copied: " + sourceId);
        progress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.SAVING_WORLD);
        boolean snapshotHeld = false;
        try {
            try (var ignored = PerformanceTimer.start(PerformanceStage.TEMPLATE_FLUSH)) {
                runtimes.holdSourceSnapshot(source.level());
                snapshotHeld = true;
                source.storage().saveDataTag(server.getWorldData());
            }
            Path dimension = source.storage().getDimensionPath(source.key());
            String stemSourceId = source.stemSourceId();
            progress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.COPYING_WORLD);
            var copy = io.<Void>submitTimed(PerformanceStage.TEMPLATE_COPY, () -> {
                long start = System.nanoTime();
                destination.publish(targetId, revision, dimension, stemSourceId);
                Veiled.LOGGER.info("Template {} copying completed in {} ms", targetId, (System.nanoTime() - start) / 1_000_000.0);
                return null;
            });
            return copy.workerFinished().thenCompose(ignored -> copy.completion())
                .whenCompleteAsync((ignored, failure) -> runtimes.releaseSourceSnapshot(source.level()), server).copy();
        } catch (RuntimeException | Error failure) {
            if (snapshotHeld) {
                try {
                    runtimes.releaseSourceSnapshot(source.level());
                } catch (RuntimeException | Error cleanup) {
                    if (cleanup != failure) failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    java.util.Set<Long> templateRevisions(String templateId) {
        return templates.revisions(templateId);
    }

}

package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.minecraft.server.MinecraftServer;

final class TemplateRevisionPublisher {
    private final MinecraftServer server;
    private final Executor serverTasks;
    private final RuntimeLevelRegistry runtimes;
    private final WorldTemplateStore templates;
    private final WorldTemplateStore matchTemplates;
    private final WorldIoExecutor io;

    TemplateRevisionPublisher(MinecraftServer server, RuntimeLevelRegistry runtimes, WorldTemplateStore templates,
            WorldTemplateStore matchTemplates, WorldIoExecutor io, Executor serverTasks) {
        this.server = server;
        this.serverTasks = serverTasks;
        this.runtimes = runtimes;
        this.templates = templates;
        this.matchTemplates = matchTemplates;
        this.io = io;
    }

    void publishTemplateRevision(String targetId, long revision, String sourceId) {
        RuntimeServerThread.require(server);
        var source = runtimes.requireRuntime(sourceId);
        runtimes.saveWorld(sourceId);
        templates.publish(targetId, revision, source.storage().getDimensionPath(source.key()), source.stemSourceId());
    }

    void deleteTemplateRevision(String templateId, long revision) {
        templates.delete(templateId, revision);
        matchTemplates.delete(templateId, revision);
    }

    boolean hasMatchTemplate(String id, long revision) { return matchTemplates.exists(id, revision); }
    CompletableFuture<Void> publishMatchTemplateAsync(String id, long revision, String source) {
        return publishTemplateRevisionAsync(id, revision, source, matchTemplates,
            net.methanium.veiled.map.publication.PublicationProgress.NONE, () -> {});
    }

    CompletableFuture<Void> publishTemplateRevisionAsync(String targetId, long revision, String sourceId,
            net.methanium.veiled.map.publication.PublicationProgress progress, Runnable finalized) {
        return publishTemplateRevisionAsync(targetId, revision, sourceId, templates, progress, finalized);
    }

    CompletableFuture<Void> publishTemplateRevisionAsync(String targetId, long revision, String sourceId, WorldTemplateStore destination,
            net.methanium.veiled.map.publication.PublicationProgress progress, Runnable finalized) {
        return publishTemplateRevisionAsync(targetId, revision, sourceId, destination, progress, finalized, new IoCancellation());
    }

    CompletableFuture<Void> publishTemplateRevisionAsync(String targetId, long revision, String sourceId, WorldTemplateStore destination,
            net.methanium.veiled.map.publication.PublicationProgress progress, Runnable finalized, IoCancellation cancellation) {
        RuntimeServerThread.require(server);
        cancellation.check();
        var source = runtimes.requireRuntime(sourceId);
        progress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.SAVING_WORLD);
        var preparation = runtimes.beginSourceSnapshot(source, cancellation);
        var result = new CompletableFuture<Void>();
        result.whenComplete((ignored, failure) -> {
            if (result.isCancelled()) {
                cancellation.request();
                serverTasks.execute(preparation::cancel);
            }
        });

        preparation.ready().thenComposeAsync(ignored -> {
            cancellation.check();
            Path dimension = source.storage().getDimensionPath(source.key());
            String stemId = source.stemSourceId();
            progress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.COPYING_WORLD);
            var copy = io.<Void>submitTimed(PerformanceStage.TEMPLATE_COPY, () -> {
                long start = System.nanoTime();
                destination.publish(targetId, revision, dimension, stemId, cancellation::requested);
                Veiled.LOGGER.info("Template {} copying completed in {} ms", targetId, (System.nanoTime() - start) / 1_000_000.0);
                return null;
            });
            return copy.workerFinished().thenCompose(returned -> copy.completion());
        }, serverTasks).whenCompleteAsync((ignored, failure) -> {
            try {
                runtimes.releaseSourceSnapshot(preparation);
                finalized.run();
            } catch (RuntimeException | Error cleanup) {
                if (failure != null && failure != cleanup) cleanup.addSuppressed(failure);
                result.completeExceptionally(cleanup);
                return;
            }
            if (failure != null) result.completeExceptionally(failure);
            else result.complete(null);
        }, serverTasks);
        return result;
    }

    java.util.Set<Long> templateRevisions(String templateId) {
        return templates.revisions(templateId);
    }

}

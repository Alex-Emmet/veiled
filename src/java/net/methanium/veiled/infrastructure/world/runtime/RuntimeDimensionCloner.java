package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

import net.methanium.veiled.infrastructure.world.storage.IoProgress;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.mixin.persistence.MinecraftServerWorldAccess;
import net.methanium.veiled.Veiled;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelStorageSource;

final class RuntimeDimensionCloner {

    private final MinecraftServer server;
    private final java.util.concurrent.Executor serverTasks;
    private final RuntimeLevelRegistry runtimes;
    private final WorldTemplateStore templates;
    private final WorldTemplateStore matchTemplates;
    private final WorldIoExecutor io;
    private final CompletableFuture<Void> recoveryReady;
    private final LevelStorageSource runtimeStorage;
    private boolean stopping;
    private static final class CancelledRelease {
        final ServerLevel level;
        final CompletableFuture<Void> settled = new CompletableFuture<>();
        RuntimeException failure;

        CancelledRelease(ServerLevel level) { this.level = level; }
    }
    private final java.util.LinkedHashMap<String, CancelledRelease> cancelledReleases = new java.util.LinkedHashMap<>();
    private final DimensionSnapshotCopier dimensionCopier = new DimensionSnapshotCopier();
    private final java.util.Set<String> preparing = new java.util.HashSet<>();
    private final java.util.Map<String, java.util.concurrent.atomic.AtomicBoolean> cloneCancellations = new java.util.HashMap<>();
    private final java.util.Map<String, java.util.concurrent.atomic.AtomicBoolean> waitingClones = new java.util.HashMap<>();
    private final java.util.Map<String, java.util.function.Consumer<IoProgress>> creationProgress = new java.util.HashMap<>();

    RuntimeDimensionCloner(MinecraftServer server, RuntimeLevelRegistry runtimes, WorldTemplateStore templates,
            WorldTemplateStore matchTemplates, WorldIoExecutor io, CompletableFuture<Void> recoveryReady, Path runtimeRoot,
            java.util.concurrent.Executor serverTasks) {
        this.server = server;
        this.serverTasks = serverTasks;
        this.runtimes = runtimes;
        this.templates = templates;
        this.matchTemplates = matchTemplates;
        this.io = io;
        this.recoveryReady = recoveryReady;
        runtimeStorage = LevelStorageSource.createDefault(runtimeRoot);
    }

    DynamicDimensionBackend.CloneWork cloneWorldOwned(WorldSource source, String targetId,
            java.util.function.Consumer<IoProgress> progress, Runnable cloneFailed) {
        RuntimeServerThread.require(server);
        if (stopping) return new DynamicDimensionBackend.CloneWork(
            CompletableFuture.failedFuture(new IllegalStateException("World backend is stopping")),
            CompletableFuture.completedFuture(null), CompletableFuture.completedFuture(null));
        if (runtimes.contains(targetId) || preparing.contains(targetId) || waitingClones.containsKey(targetId)) {
            throw new IllegalStateException("Runtime dimension already exists: " + targetId);
        }
        progress.accept(new IoProgress("runtime recovery",
            IoProgress.Unit.NONE, 0, 0,
            IoProgress.State.QUEUED));
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        waitingClones.put(targetId, cancelled);
        creationProgress.put(targetId, progress);
        var result = new CompletableFuture<ServerLevel>();
        result.whenComplete((ignored, failure) -> { if (result.isCancelled()) cancelled.set(true); });
        var quiesced = new CompletableFuture<Void>();
        var settled = new CompletableFuture<Void>();
        List<CompletableFuture<Void>> cleanupReceipts = new ArrayList<>();
        var attached = recoveryReady.thenComposeAsync(ignored -> {
            if (cancelled.get()) return CompletableFuture.<ServerLevel>failedFuture(
                new java.util.concurrent.CancellationException("Runtime creation cancelled before recovery"));
            if (!(source instanceof WorldSource.Template template))
                return beginClone(source, null, targetId, cancelled, progress, cleanupReceipts);

            var descriptor = io.submit(() -> RuntimeTemplateSource.find(sourceTemplates(template), template.templateId(), template.revision()));
            return descriptor.workerFinished().thenCompose(nothing -> descriptor.completion()).thenComposeAsync(resolved -> {
                if (cancelled.get()) return CompletableFuture.failedFuture(
                    new java.util.concurrent.CancellationException("Runtime creation cancelled before template attachment"));
                if (resolved == null) return CompletableFuture.failedFuture(
                    new IllegalStateException("Missing map template revision: " + template.templateId()));
                return beginClone(source, resolved, targetId, cancelled, progress, cleanupReceipts);
            }, serverTasks);
        }, serverTasks);
        attached.whenCompleteAsync((level, failure) -> {
            waitingClones.remove(targetId, cancelled);
            creationProgress.remove(targetId, progress);
            try {
                if (failure != null) {
                    var cause = net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure);
                    if (!(cause instanceof java.util.concurrent.CancellationException)) cloneFailed.run();
                    result.completeExceptionally(failure);
                } else if (cancelled.get() || !result.complete(level)) {
                    cleanupReceipts.add(retireClone(targetId, level));
                    result.completeExceptionally(new java.util.concurrent.CancellationException("Runtime creation cancelled"));
                }
                quiesced.complete(null);
                CompletableFuture.allOf(cleanupReceipts.toArray(CompletableFuture[]::new)).whenComplete((ignored, cleanupFailure) -> {
                    if (cleanupFailure == null) settled.complete(null);
                    else settled.completeExceptionally(cleanupFailure);
                });
            } catch (RuntimeException | Error handoffFailure) {
                result.completeExceptionally(handoffFailure);
                quiesced.completeExceptionally(handoffFailure);
                settled.completeExceptionally(handoffFailure);
            }
        }, serverTasks);
        return new DynamicDimensionBackend.CloneWork(result, quiesced, settled);
    }

    private CompletableFuture<ServerLevel> beginClone(WorldSource source, RuntimeTemplateSource template, String targetId,
            java.util.concurrent.atomic.AtomicBoolean cancelled,
            java.util.function.Consumer<IoProgress> progress, List<CompletableFuture<Void>> cleanupReceipts) {
        RuntimeServerThread.require(server);
        if (stopping) return CompletableFuture.failedFuture(new IllegalStateException("World backend is stopping"));
        if (runtimes.contains(targetId) || !preparing.add(targetId)) {
            throw new IllegalStateException("Runtime dimension already exists: " + targetId);
        }
        cloneCancellations.put(targetId, cancelled);
        try {
            Veiled.LOGGER.info("Creating runtime {} from {}", targetId, describe(source));
            String stemSourceId = stemSourceId(source, template);
            ResourceKey<Level> sourceKey = levelKey(stemSourceId);
            Identifier targetIdentifier = RuntimeDimensionIds.create(targetId);
            ResourceKey<Level> targetKey = ResourceKey.create(Registries.DIMENSION, targetIdentifier);
            if (server.getLevel(targetKey) != null) {
                throw new IllegalStateException("Runtime dimension already exists: " + targetId);
            }

            ResourceKey<LevelStem> stemKey = ResourceKey.create(Registries.LEVEL_STEM, sourceKey.identifier());
            LevelStem stem = server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM)
                .getValue(stemKey);
            if (stem == null) throw new IllegalStateException("Unknown map dimension template: " + stemSourceId);
            Path root = runtimes.runtimeDirectory(targetId);
            Path sourceDimension = switch (source) {
                case WorldSource.Template ignored -> template.dimensionData();
                case WorldSource.ExistingLevel ignored -> {
                    ServerLevel level = server.getLevel(sourceKey);
                    if (level == null) throw net.methanium.veiled.server.runtime.VeiledOperationException.translated(
                        "error.veiled.world.level_unloaded", sourceKey.identifier());
                    yield ((MinecraftServerWorldAccess) server).veiled$storageAccess().getDimensionPath(sourceKey);
                }
                case WorldSource.Directory directory -> validateWorldDirectory(directory.path());
                case WorldSource.Generated ignored -> null;
            };
            ServerLevel snapshotSource = source instanceof WorldSource.ExistingLevel ? server.getLevel(sourceKey) : null;
            if (snapshotSource != null) runtimes.holdSourceSnapshot(snapshotSource);
            CompletableFuture<ServerLevel> ready;
            try {
                var cancellation = new IoCancellation(cancelled::get,
                    value -> progress.accept(new IoProgress(
                        "runtime " + value.operation(), value.unit(), value.completed(), value.total(), value.state())));
                cancellation.report("copy", IoProgress.State.QUEUED);
                var enteredStorage = new java.util.concurrent.atomic.AtomicBoolean();
                var copiedStorage = new java.util.concurrent.atomic.AtomicReference<LevelStorageSource.LevelStorageAccess>();
                var copy = io.submitTimed(net.methanium.veiled.debug.performance.PerformanceStage.TEMPLATE_COPY, () -> {
                    cancellation.report("copy", IoProgress.State.RUNNING);
                    if (source instanceof WorldSource.Template managed) {
                        var sourceTemplates = sourceTemplates(managed);
                        if (managed.allowLegacyEditor() && !sourceTemplates.hasManifest(managed.templateId(), managed.revision())) {
                            Veiled.LOGGER.warn("Opening legacy template {}@{} for editing without an integrity manifest; save a new revision before playing",
                                managed.templateId(), managed.revision());
                        } else {
                            try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                                    net.methanium.veiled.debug.performance.PerformanceStage.TEMPLATE_VERIFY)) {
                                var validation = sourceTemplates.validate(managed.templateId(), managed.revision(), true, cancellation);
                                if (!validation.valid()) throw new IOException(validation.reason());
                            }
                        }
                    }
                    cancellation.check();
                    enteredStorage.set(true);
                    Files.createDirectories(root);
                    var storage = runtimeStorage.createAccess(targetId);
                    copiedStorage.set(storage);
                    cancellation.check();
                    if (sourceDimension != null) dimensionCopier.copyDimension(
                        sourceDimension, storage.getDimensionPath(targetKey), cancellation);
                    cancellation.check();
                    return storage;
                });
                copy.completion().whenComplete((ignored, failure) -> {
                    if (failure != null) cancelled.set(true);
                });
                ready = copy.workerFinished().thenCompose(ignored -> copy.completion()).handleAsync((storage, failure) -> {
                    if (failure != null || cancelled.get()) {
                        if (enteredStorage.get()) {
                            cleanupReceipts.add(runtimes.retireFailedStorage(targetId, copiedStorage.get(), root));
                            cancellation.report("copy", IoProgress.State.CLEANING);
                        }
                        if (failure != null) throw new java.util.concurrent.CompletionException(failure);
                        throw new java.util.concurrent.CancellationException("Runtime creation cancelled");
                    }
                    return runtimes.attachRuntime(targetId, storage, targetKey, stem, root, stemSourceId,
                        cleanupReceipts::add, level -> retireClone(targetId, level));
                }, serverTasks);
            } catch (Throwable failure) {
                ready = CompletableFuture.failedFuture(failure);
            }
            return ready.whenCompleteAsync((level, failure) -> {
                preparing.remove(targetId);
                cloneCancellations.remove(targetId, cancelled);
                if (snapshotSource != null) {
                    try { runtimes.releaseSourceSnapshot(snapshotSource); }
                    catch (RuntimeException cleanup) {
                        cleanupReceipts.add(CompletableFuture.failedFuture(cleanup));
                        if (level != null) cleanupReceipts.add(retireClone(targetId, level));
                        throw cleanup;
                    }
                }
            }, serverTasks);
        } catch (Throwable failure) {
            preparing.remove(targetId);
            cloneCancellations.remove(targetId, cancelled);
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    void cancelClone(String runtimeId) {
        RuntimeServerThread.require(server);
        var cancelled = cloneCancellations.get(runtimeId);
        if (cancelled != null) cancelled.set(true);
        cancelled = waitingClones.get(runtimeId);
        if (cancelled != null) cancelled.set(true);
        var progress = creationProgress.get(runtimeId);
        if (progress != null) progress.accept(new IoProgress("runtime", IoProgress.Unit.NONE, 0, 0, IoProgress.State.CANCELLING));
    }

    void stop() {
        RuntimeServerThread.require(server);
        stopping = true;
        cloneCancellations.values().forEach(flag -> flag.set(true));
        waitingClones.values().forEach(flag -> flag.set(true));
    }

    boolean isSettled() {
        return waitingClones.isEmpty() && preparing.isEmpty();
    }

    CompletableFuture<Void> retireClone(String id, ServerLevel level) {
        RuntimeServerThread.require(server);
        var pending = cancelledReleases.computeIfAbsent(id, ignored -> new CancelledRelease(level));
        if (pending.level != level) throw new IllegalStateException("Runtime clone identity changed: " + id);
        return pending.settled.copy();
    }

    boolean retryCancelledReleases(WorldWorkBudget budget) {
        RuntimeServerThread.require(server);
        int allowance = Math.min(8, cancelledReleases.size());
        for (int i = 0; i < allowance && budget.tryProbe(); i++) {
            var entry = cancelledReleases.pollFirstEntry();
            var release = entry.getValue();
            try {
                if (!runtimes.contains(entry.getKey(), release.level) || runtimes.advanceDeleteWorld(entry.getKey(), budget)) {
                    release.settled.complete(null);
                    continue;
                }
            } catch (RuntimeException failure) {
                if (release.failure == null || release.failure.getClass() != failure.getClass()
                        || !java.util.Objects.equals(release.failure.getMessage(), failure.getMessage())) {
                    Veiled.LOGGER.warn("Cancelled runtime {} cleanup will retry", entry.getKey(), failure);
                }
                release.failure = failure;
            }
            cancelledReleases.put(entry.getKey(), release);
        }
        return cancelledReleases.isEmpty();
    }

    int preparingCount() {
        return preparing.size();
    }


    private String stemSourceId(WorldSource source, RuntimeTemplateSource template) {
        return switch (source) {
            case WorldSource.Template ignored -> template.stemSourceId();
            case WorldSource.ExistingLevel existing -> existing.levelId();
            case WorldSource.Directory directory -> directory.stemSourceId();
            case WorldSource.Generated generated -> generated.stemSourceId();
        };
    }

    private Path validateWorldDirectory(Path requested) throws IOException {
        Path serverFolder = FabricLoader.getInstance().getGameDir().toRealPath();
        Path world = requested.isAbsolute() ? requested.toRealPath() : serverFolder.resolve(requested).toRealPath();
        if (!world.startsWith(serverFolder)) throw net.methanium.veiled.server.runtime.VeiledOperationException.translated(
            "error.veiled.world.import_outside_server", requested);
        if (!Files.isRegularFile(world.resolve("level.dat")))
            throw net.methanium.veiled.server.runtime.VeiledOperationException.translated("error.veiled.world.import_level_missing", requested);
        if (!Files.isDirectory(world.resolve("region")))
            throw net.methanium.veiled.server.runtime.VeiledOperationException.translated("error.veiled.world.import_regions_missing", requested);
        return world;
    }

    private WorldTemplateStore sourceTemplates(WorldSource.Template source) {
        if (source.store() != null) return source.matchVariant() ? source.store().matchVariants() : source.store();
        return source.matchVariant() ? matchTemplates : templates;
    }

    private static String describe(WorldSource source) {
        return switch (source) {
            case WorldSource.Template template -> "template " + template.templateId() + "@" + template.revision();
            case WorldSource.ExistingLevel level -> "loaded level " + level.levelId();
            case WorldSource.Directory directory -> "world directory " + directory.path();
            case WorldSource.Generated generated -> "generated stem " + generated.stemSourceId();
        };
    }

    private static ResourceKey<Level> levelKey(String id) {
        return ResourceKey.create(Registries.DIMENSION, Identifier.parse(id));
    }

}

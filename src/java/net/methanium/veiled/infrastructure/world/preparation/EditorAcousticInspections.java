package net.methanium.veiled.infrastructure.world.preparation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationCoordinator;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

final class EditorAcousticInspections {
    private final MinecraftServer server;
    private final WorldPreparationService preparation;
    private final AcousticCompilationCoordinator acoustics;
    private final int geometryCacheSections;
    private final Consumer<RuntimeMap> validate;
    private final Map<AcousticCompilationKey, CompletableFuture<AcousticTopology>> inspections = new HashMap<>();
    private final Map<AcousticCompilationKey, ChunkPreparationHandle> inspectionLoads = new HashMap<>();

    EditorAcousticInspections(MinecraftServer server, WorldPreparationService preparation,
            AcousticCompilationCoordinator acoustics, int geometryCacheSections, Consumer<RuntimeMap> validate) {
        this.server = server; this.preparation = preparation; this.acoustics = acoustics;
        this.geometryCacheSections = geometryCacheSections; this.validate = validate;
    }

    CompletableFuture<AcousticTopology> compile(RuntimeMap runtime, MapDefinition definition, AcousticCompilationKey key) {
        validate.accept(runtime);
        var cached = acoustics.cachedOwned(key);
        var geometryStore = net.methanium.veiled.map.runtime.EditorWorldMutationTracker.geometry(runtime.level());
        if (geometryStore != null) geometryStore.snapshots.maximumSections(geometryCacheSections);
        if (cached.isPresent()) {
            var owned = cached.get();
            return owned.completion().thenCombine(owned.workerFinished(), (topology, ignored) -> topology);
        }
        var existing = inspections.get(key);
        if (existing != null) return existing.copy();
        long loadingStarted = System.nanoTime();
        net.methanium.veiled.map.runtime.EditorWorldMutationTracker.protect(runtime.level());
        final ChunkPreparationHandle loading;
        try { loading = preparation.prepareAcousticAreaAsync(runtime.level(), definition); }
        catch (RuntimeException failure) {
            net.methanium.veiled.map.runtime.EditorWorldMutationTracker.unprotect(runtime.level());
            throw failure;
        }
        inspectionLoads.put(key, loading);
        var work = loading.future().thenComposeAsync(lease -> {
            try {
                net.methanium.veiled.Veiled.LOGGER.info("Map {} chunk loading completed in {} ms", definition.id(),
                    (System.nanoTime() - loadingStarted) / 1_000_000.0);
                validate.accept(runtime);
                var compilation = acoustics.submitOwned(key, runtime.level(), definition);
                return compilation.completion().handle((value, failure) -> new CompilationResult(value, failure))
                    .thenCombineAsync(compilation.workerFinished(), (completed, ignored) -> {
                        if (completed.failure() != null) throw new java.util.concurrent.CompletionException(completed.failure());
                        return completed.topology();
                    }, server).whenCompleteAsync((ignored, failure) -> lease.release(), server);
            } catch (RuntimeException failure) {
                lease.release();
                return CompletableFuture.failedFuture(failure);
            }
        }, server);
        var result = new CompletableFuture<AcousticTopology>();
        inspections.put(key, result);
        work.whenCompleteAsync((topology, failure) -> {
            net.methanium.veiled.map.runtime.EditorWorldMutationTracker.unprotect(runtime.level());
            inspections.remove(key, result);
            inspectionLoads.remove(key, loading);
            if (failure == null) result.complete(topology); else result.completeExceptionally(failure);
        }, server);
        return result.copy();
    }

    private record CompilationResult(AcousticTopology topology, Throwable failure) {}

    Optional<MatchPreparationProgress> progress(AcousticCompilationKey key) {
        var chunks = inspectionLoads.get(key);
        if (chunks != null && !chunks.future().isDone()) return java.util.Optional.of(new MatchPreparationProgress(
            MatchPreparationStage.LOADING_CHUNKS, chunks.completedChunks(), chunks.requiredChunks(), ""));
        return acoustics.progress(key).map(value -> new MatchPreparationProgress(
            value.phase() == net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationJob.Phase.BUILDING_ROOMS
                ? MatchPreparationStage.BUILDING_ROOMS : MatchPreparationStage.SCANNING_ACOUSTICS,
            value.totalSections() != 0 ? value.processedSections() : value.scannedCells(),
            value.totalSections() != 0 ? Math.max(0, value.totalSections()) : value.totalCells(),
            value.totalSections() != 0 ? "copied=" + value.copiedSections() + ", reused=" + value.reusedSections() : "cells"));
    }

    void invalidate(String runtimeId, java.util.function.Supplier<ServerLevel> currentLevel) {
        acoustics.invalidateRuntime(runtimeId);
        var level = currentLevel.get();
        var geometry = level == null ? null : net.methanium.veiled.map.runtime.EditorWorldMutationTracker.geometry(level);
        if (geometry != null) geometry.dirty.invalidateAll();
    }

    void cancel(String runtimeId) {
        acoustics.invalidateRuntime(runtimeId);
        for (var entry : List.copyOf(inspectionLoads.entrySet())) {
            if (entry.getKey().runtimeId().equals(runtimeId)) entry.getValue().cancel();
        }
    }

    boolean shutdownSettled() { return inspections.isEmpty(); }

    void cancelAll() {
        for (var handle : List.copyOf(inspectionLoads.values())) handle.cancel();
    }
}

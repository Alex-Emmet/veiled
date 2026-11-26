package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationCoordinator;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;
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
    private final Map<AcousticCompilationKey, CompletableFuture<MapCompilationResult>> inspections = new HashMap<>();
    private final Map<AcousticCompilationKey, ChunkPreparationHandle> inspectionLoads = new HashMap<>();

    EditorAcousticInspections(MinecraftServer server, WorldPreparationService preparation,
            AcousticCompilationCoordinator acoustics, int geometryCacheSections, Consumer<RuntimeMap> validate) {
        this.server = server; this.preparation = preparation; this.acoustics = acoustics;
        this.geometryCacheSections = geometryCacheSections; this.validate = validate;
    }

    CompletableFuture<MapCompilationResult> compile(RuntimeMap runtime, MapDefinition definition, AcousticCompilationKey key) {
        return compile(runtime, definition, key, new PreparationTrace(java.util.UUID.randomUUID()));
    }

    CompletableFuture<MapCompilationResult> compile(RuntimeMap runtime, MapDefinition definition, AcousticCompilationKey key,
            PreparationTrace trace) {
        return compile(runtime, definition, key, trace, null);
    }

    CompletableFuture<MapCompilationResult> compile(RuntimeMap runtime, MapDefinition definition, AcousticCompilationKey key,
            PreparationTrace trace, NavigationCompileSource source) {
        validate.accept(runtime);
        var cached = acoustics.cachedOwned(key);
        var geometryStore = net.methanium.veiled.map.runtime.EditorWorldMutationTracker.geometry(runtime.level());
        if (geometryStore != null) geometryStore.snapshots.maximumSections(geometryCacheSections);
        if (cached.isPresent()) {
            var owned = cached.get();
            return owned.completion().thenCombine(owned.workerFinished(), (topology, ignored) -> topology);
        }
        boolean publication = key.purpose() == AcousticCompilationKey.Purpose.PUBLICATION;
        var existing = inspections.get(key);
        if (existing != null) {
            if (publication) throw new IllegalStateException("Publication compilation already owned");
            return existing.copy();
        }
        long loadingStarted = System.nanoTime();
        var loadSpan = trace.enterAwait(PreparationTrace.Stage.CHUNK_LOAD, trace.now(), PreparationTrace.Stage.ACCEPTED);
        net.methanium.veiled.map.runtime.EditorWorldMutationTracker.protect(runtime.level());
        final ChunkPreparationHandle loading;
        try { loading = preparation.prepareAcousticAreaAsync(runtime.level(), definition); }
        catch (RuntimeException failure) {
            loadSpan.close();
            net.methanium.veiled.map.runtime.EditorWorldMutationTracker.unprotect(runtime.level());
            throw failure;
        }
        inspectionLoads.put(key, loading);
        var work = loading.future().whenComplete((lease, failure) -> {
            if (failure == null) loadSpan.complete(loading.completedChunks(), 0);
            loadSpan.close();
        }).thenComposeAsync(lease -> {
            try {
                net.methanium.veiled.Veiled.LOGGER.info("Map {} chunk loading completed in {} ms", definition.id(),
                    (System.nanoTime() - loadingStarted) / 1_000_000.0);
                validate.accept(runtime);
                var compilation = acoustics.submitOwned(key, runtime.level(), definition, trace, source);
                var settled = compilation.workerFinished().handle((ignored, failure) -> failure);
                return compilation.completion().handle(CompilationDelivery::new)
                    .thenCombineAsync(settled, (delivery, settlementFailure) -> {
                        try {
                            lease.release();
                            if (delivery.failure() != null) throw new java.util.concurrent.CompletionException(delivery.failure());
                            if (settlementFailure != null) throw new java.util.concurrent.CompletionException(settlementFailure);
                            validate.accept(runtime);
                            return delivery.products();
                        } catch (RuntimeException | Error failure) {
                            if (publication && delivery.products() != null) delivery.products().discard();
                            throw failure;
                        }
                    }, server);
            } catch (RuntimeException failure) {
                lease.release();
                return CompletableFuture.failedFuture(failure);
            }
        }, server);
        var result = new CompletableFuture<MapCompilationResult>();
        inspections.put(key, result);
        work.whenCompleteAsync((products, failure) -> {
            net.methanium.veiled.map.runtime.EditorWorldMutationTracker.unprotect(runtime.level());
            inspections.remove(key, result);
            inspectionLoads.remove(key, loading);
            if (failure != null) result.completeExceptionally(failure);
            else if (!result.complete(products) && publication) products.discard();
        }, server);
        return publication ? result : result.copy();
    }

    private record CompilationDelivery(MapCompilationResult products, Throwable failure) {}

    Optional<MatchPreparationProgress> progress(AcousticCompilationKey key) {
        var chunks = inspectionLoads.get(key);
        if (chunks != null && !chunks.future().isDone()) return java.util.Optional.of(new MatchPreparationProgress(
            MatchPreparationStage.LOADING_CHUNKS, chunks.completedChunks(), chunks.requiredChunks(), ""));
        return acoustics.progress(key).map(value -> new MatchPreparationProgress(
            value.phase() == net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationJob.Phase.BUILDING_ROOMS
                ? MatchPreparationStage.BUILDING_ROOMS : MatchPreparationStage.SCANNING_ACOUSTICS,
            value.totalSections() != 0 ? value.processedSections() : value.scannedCells(),
            value.totalSections() != 0 ? Math.max(0, value.totalSections()) : value.totalCells(),
            value.totalSections() != 0 ? "copied=" + value.copiedSections() + ", reused=" + value.reusedSections()
                + ", waiting=" + value.waiting() : "cells",
            value.waiting() != net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationProgress.CaptureWait.NONE));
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

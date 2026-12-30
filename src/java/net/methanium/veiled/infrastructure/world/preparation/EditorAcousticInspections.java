package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationCoordinator;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

final class EditorAcousticInspections {
    private final MinecraftServer server;
    private final WorldPreparationService preparation;
    private final AcousticCompilationCoordinator acoustics;
    private final int geometryCacheSections;
    private final Consumer<RuntimeMap> validate;
    private final RuntimeRetirements.WorkSettlements runtimeWork;
    private final Function<AutoCloseable, CompletableFuture<Void>> retireCleanup;
    private final Map<AcousticCompilationKey, Inspection> inspections = new HashMap<>();

    private static final class Inspection {
        final CompletableFuture<MapCompilationResult> result = new CompletableFuture<>();
        final CompletableFuture<Void> settled = new CompletableFuture<>();
        final java.util.List<CompletableFuture<Void>> cleanups = new java.util.ArrayList<>();
        CompletableFuture<Void> compiler = CompletableFuture.completedFuture(null);
        ChunkPreparationHandle loading;
        CompletableFuture<Void> sealing = CompletableFuture.completedFuture(null);
        boolean captureProtected = true;
        boolean cancelled;

        void cancel() {
            cancelled = true;
            loading.cancel();
        }
    }

    EditorAcousticInspections(MinecraftServer server, WorldPreparationService preparation,
            AcousticCompilationCoordinator acoustics, int geometryCacheSections, Consumer<RuntimeMap> validate,
            RuntimeRetirements.WorkSettlements runtimeWork, Function<AutoCloseable, CompletableFuture<Void>> retireCleanup) {
        this.server = server; this.preparation = preparation; this.acoustics = acoustics;
        this.geometryCacheSections = geometryCacheSections; this.validate = validate;
        this.runtimeWork = runtimeWork;
        this.retireCleanup = retireCleanup;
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
        return compile(runtime, definition, key, trace, source, null);
    }

    CompletableFuture<MapCompilationResult> compile(RuntimeMap runtime, MapDefinition definition, AcousticCompilationKey key,
            PreparationTrace trace, NavigationCompileSource source, Supplier<CompletableFuture<Void>> sealEditor) {
        return compile(runtime, definition, key, trace, source, sealEditor, null);
    }

    CompletableFuture<MapCompilationResult> compile(RuntimeMap runtime, MapDefinition definition, AcousticCompilationKey key,
            PreparationTrace trace, NavigationCompileSource source, Supplier<CompletableFuture<Void>> sealEditor,
            java.util.concurrent.Callable<AcousticTopology> retainedAcoustics) {
        validate.accept(runtime);
        runtimeWork.requireAccepting(runtime.runtimeId());
        boolean publication = key.purpose() == AcousticCompilationKey.Purpose.PUBLICATION;
        var existing = inspections.get(key);
        if (existing != null) {
            if (publication) throw new IllegalStateException("Publication compilation already owned");
            return existing.result.copy();
        }
        var cached = acoustics.cachedOwned(key);
        var geometryStore = EditorWorldMutationTracker.geometry(runtime.level());
        if (geometryStore != null) geometryStore.snapshots.maximumSections(geometryCacheSections);
        if (cached.isPresent()) {
            var owned = cached.get();
            return owned.completion().thenCombine(owned.ownershipSettled(), (topology, ignored) -> topology);
        }
        var inspection = new Inspection();
        runtimeWork.retain(runtime.runtimeId(), inspection, inspection.settled);
        var loadSpan = trace.enterAwait(PreparationTrace.Stage.CHUNK_LOAD, trace.now(), PreparationTrace.Stage.ACCEPTED);
        EditorWorldMutationTracker.protect(runtime.level());
        final WorldPreparationService.AcousticCaptureChunkWindow columns;
        try { columns = preparation.prepareAcousticCapture(runtime.level(), definition); }
        catch (RuntimeException | Error failure) {
            try {
                loadSpan.close();
                EditorWorldMutationTracker.unprotect(runtime.level());
                inspection.settled.complete(null);
            } catch (RuntimeException cleanupFailure) {
                inspection.settled.completeExceptionally(cleanupFailure);
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
        var loading = columns.handle();
        inspection.loading = loading;
        inspection.cleanups.add(columns.retirement());
        inspections.put(key, inspection);
        loading.future().whenComplete((lease, failure) -> {
            if (failure == null) loadSpan.complete(loading.completedChunks(), 0);
            loadSpan.close();
        });
        CompletableFuture<MapCompilationResult> work;
        try {
            Supplier<CompletableFuture<Void>> beforeCompile = sealEditor == null ? null : () -> {
                loading.cancel();
                inspection.sealing = columns.retirement().thenComposeAsync(ignored -> {
                    if (inspection.cancelled) throw new CancellationException("Inspection cancelled before world capture");
                    EditorWorldMutationTracker.unprotect(runtime.level());
                    inspection.captureProtected = false;
                    return sealEditor.get();
                }, server);
                return inspection.sealing;
            };
            var compilation = acoustics.submitOwned(key, runtime.level(), definition, trace, source, columns, beforeCompile, retainedAcoustics);
            inspection.compiler = compilation.ownershipSettled();
            var settled = compilation.workerFinished().handleAsync((ignored, failure) -> inspection.sealing
                .handle((sealed, sealingFailure) -> failure == null ? sealingFailure : failure), server).thenCompose(Function.identity());
            work = compilation.completion().handle(CompilationDelivery::new)
                .thenCombineAsync(settled, (delivery, settlementFailure) -> {
                    try {
                        if (delivery.failure() != null) throw new CompletionException(delivery.failure());
                        if (settlementFailure != null) throw new CompletionException(settlementFailure);
                        if (inspection.cancelled) throw new CancellationException("Inspection cancelled before delivery");
                        if (sealEditor == null) validate.accept(runtime);
                        return delivery.products();
                    } catch (RuntimeException | Error failure) {
                        if (publication && delivery.products() != null) discard(inspection, delivery.products());
                        throw failure;
                    }
                }, server);
        } catch (RuntimeException | Error failure) {
            work = CompletableFuture.failedFuture(failure);
        }
        work.whenCompleteAsync((products, failure) -> {
            try {
                loading.cancel();
                columns.retirement().whenCompleteAsync((ignored, retirementFailure) ->
                    finish(runtime, key, inspection, products, failure == null ? retirementFailure : failure), server);
            } catch (RuntimeException | Error retirementFailure) {
                inspection.cleanups.add(CompletableFuture.failedFuture(retirementFailure));
                finish(runtime, key, inspection, products, retirementFailure);
            }
        }, server);
        return publication ? inspection.result : inspection.result.copy();
    }

    private void finish(RuntimeMap runtime, AcousticCompilationKey key, Inspection inspection,
            MapCompilationResult products, Throwable failure) {
        boolean publication = key.purpose() == AcousticCompilationKey.Purpose.PUBLICATION;
        if (publication) inspections.remove(key, inspection);
        try {
            if (inspection.captureProtected) EditorWorldMutationTracker.unprotect(runtime.level());
            if (failure == null && inspection.cancelled)
                failure = new CancellationException("Inspection cancelled before delivery");
            if (publication) {
                if (failure != null) {
                    inspection.result.completeExceptionally(failure);
                    if (products != null) discard(inspection, products);
                } else if (!inspection.result.complete(products)) {
                    discard(inspection, products);
                }
            }
        } catch (RuntimeException | Error cleanupFailure) {
            if (publication && products != null && !inspection.result.isDone()) discard(inspection, products);
            if (publication) inspection.result.completeExceptionally(cleanupFailure);
            else failure = cleanupFailure;
            inspection.cleanups.add(CompletableFuture.failedFuture(cleanupFailure));
        } finally {
            inspection.cleanups.add(inspection.compiler);
            CompletableFuture.allOf(inspection.cleanups.toArray(CompletableFuture[]::new))
                .whenComplete((nothing, settlementFailure) -> {
                    if (settlementFailure == null) inspection.settled.complete(null);
                    else inspection.settled.completeExceptionally(settlementFailure);
                });
        }
        if (!publication) {
            var deliveryFailure = failure;
            inspection.settled.whenCompleteAsync((ignored, settlementFailure) -> {
                inspections.remove(key, inspection);
                var rejected = deliveryFailure == null ? settlementFailure : deliveryFailure;
                if (rejected != null) {
                    inspection.result.completeExceptionally(rejected);
                    return;
                }
                try {
                    if (inspection.cancelled) throw new CancellationException("Inspection cancelled before delivery");
                    runtimeWork.requireAccepting(runtime.runtimeId());
                    validate.accept(runtime);
                    inspection.result.complete(products);
                } catch (RuntimeException | Error unavailable) {
                    inspection.result.completeExceptionally(unavailable);
                }
            }, server);
        }
    }

    private void discard(Inspection inspection, MapCompilationResult products) {
        try {
            inspection.cleanups.add(retireCleanup.apply(products));
        } catch (RuntimeException failure) {
            inspection.cleanups.add(CompletableFuture.failedFuture(failure));
            products.discard();
            throw failure;
        }
    }

    private record CompilationDelivery(MapCompilationResult products, Throwable failure) {}

    Optional<MatchPreparationProgress> progress(AcousticCompilationKey key) {
        return acoustics.progress(key)
            .filter(value -> value.phase() != net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationJob.Phase.SEALED)
            .map(value -> new MatchPreparationProgress(
            value.phase() == net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationJob.Phase.BUILDING_ROOMS
                ? MatchPreparationStage.BUILDING_ROOMS : MatchPreparationStage.SCANNING_ACOUSTICS,
            value.totalSections() != 0 ? value.processedSections() : value.scannedCells(),
            value.totalSections() != 0 ? Math.max(0, value.totalSections()) : value.totalCells(),
            value.totalSections() != 0 ? "copied=" + value.copiedSections() + ", reused=" + value.reusedSections()
                + ", waiting=" + value.waiting() : "cells",
            value.waiting() != net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationProgress.CaptureWait.NONE));
    }

    void invalidate(String runtimeId, java.util.function.Supplier<ServerLevel> currentLevel) {
        acoustics.invalidateRuntimeGeometry(runtimeId);
        var level = currentLevel.get();
        var geometry = level == null ? null : net.methanium.veiled.map.runtime.EditorWorldMutationTracker.geometry(level);
        if (geometry != null) geometry.dirty.invalidateAll();
    }

    void cancel(String runtimeId) {
        for (var entry : List.copyOf(inspections.entrySet())) {
            if (entry.getKey().runtimeId().equals(runtimeId)) entry.getValue().cancel();
        }
        acoustics.invalidateRuntime(runtimeId);
    }

    boolean shutdownSettled() { return inspections.isEmpty(); }

    void cancelAll() {
        for (var inspection : List.copyOf(inspections.values())) inspection.cancel();
    }
}

package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.model.MapDefinition;
import net.minecraft.server.level.ServerLevel;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;

public final class AcousticCompilationCoordinator {
    private final AcousticCompilationBudget budget;
    private final java.util.concurrent.Executor worker;
    private final java.util.concurrent.Executor captureWriter;
    private final PartitionWindow partitions;
    private final net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.CaptureCredits captureCredits;
    private final Map<AcousticCompilationKey, AcousticCompilationJob> jobs = new LinkedHashMap<>();
    private record Cached(MapCompilationResult result, CompletableFuture<Void> workerFinished,
            CompletableFuture<Void> ownershipSettled) {}
    private final Map<AcousticCompilationKey, Cached> cache = new HashMap<>();
    private int rotation;
    private final net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode navigationMode;
    private final NavigationArtifactStore staging;
    private final AcousticArtifactStore acousticStaging;

    private final java.util.function.Function<AutoCloseable, CompletableFuture<Void>> cleanupAdmission;

    public AcousticCompilationCoordinator(AcousticCompilationBudget budget) {
        this(budget, java.util.concurrent.ForkJoinPool.commonPool());
    }
    public AcousticCompilationCoordinator(AcousticCompilationBudget budget, java.util.concurrent.Executor worker) {
        this(budget, worker, net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.REQUIRED);
    }
    public AcousticCompilationCoordinator(AcousticCompilationBudget budget, java.util.concurrent.Executor worker,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode navigationMode) {
        this(budget, worker, navigationMode, null);
    }

    public AcousticCompilationCoordinator(AcousticCompilationBudget budget, java.util.concurrent.Executor worker,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode navigationMode,
            NavigationArtifactStore staging) {
        this(budget, worker, navigationMode, staging, null);
    }

    public AcousticCompilationCoordinator(AcousticCompilationBudget budget, java.util.concurrent.Executor worker,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode navigationMode,
            NavigationArtifactStore staging, AcousticArtifactStore acousticStaging) {
        this(budget, worker, navigationMode, staging, acousticStaging, worker, 1, null);
    }

    public AcousticCompilationCoordinator(AcousticCompilationBudget budget, java.util.concurrent.Executor worker,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode navigationMode,
            NavigationArtifactStore staging, AcousticArtifactStore acousticStaging,
            java.util.concurrent.Executor captureWriter, int captureBatches, PartitionWindow partitions) {
        this(budget, worker, navigationMode, staging, acousticStaging, captureWriter, captureBatches, partitions, null);
    }

    public AcousticCompilationCoordinator(AcousticCompilationBudget budget, java.util.concurrent.Executor worker,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode navigationMode,
            NavigationArtifactStore staging, AcousticArtifactStore acousticStaging,
            java.util.concurrent.Executor captureWriter, int captureBatches, PartitionWindow partitions,
            java.util.function.Function<AutoCloseable, CompletableFuture<Void>> cleanupAdmission) {
        this.cleanupAdmission = cleanupAdmission;
        this.budget = budget;
        this.captureWriter = captureWriter;
        this.partitions = partitions;
        captureCredits = new net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.CaptureCredits(
            captureBatches, AcousticCaptureSpool.BATCH_BYTES);
        this.worker = worker;
        this.navigationMode = navigationMode;
        this.staging = staging;
        this.acousticStaging = acousticStaging;
    }
    public Optional<AcousticCompilationProgress> progress(AcousticCompilationKey key) {
        var job = jobs.get(key);
        return job == null ? Optional.empty() : Optional.of(job.progress());
    }
    public int jobCount() { return jobs.size(); }
    public int cacheCount() { return cache.size(); }
    public Optional<Handle> cachedOwned(AcousticCompilationKey key) {
        var cached = cache.get(key);
        return cached == null ? Optional.empty() : Optional.of(new Handle(
            CompletableFuture.completedFuture(cached.result()), cached.workerFinished().copy(), cached.ownershipSettled().copy()));
    }

    public record Handle(CompletableFuture<MapCompilationResult> completion, CompletableFuture<Void> workerFinished,
            CompletableFuture<Void> ownershipSettled) {}

    public CompletableFuture<MapCompilationResult> submit(AcousticCompilationKey key, ServerLevel level, MapDefinition map) {
        return submitOwned(key, level, map).completion();
    }
    public Handle submitOwned(AcousticCompilationKey key, ServerLevel level, MapDefinition map) {
        return submitOwned(key, level, map, new PreparationTrace(java.util.UUID.randomUUID()));
    }

    public Handle submitOwned(AcousticCompilationKey key, ServerLevel level, MapDefinition map, PreparationTrace trace) {
        return submitOwned(key, level, map, trace, null);
    }

    public Handle submitOwned(AcousticCompilationKey key, ServerLevel level, MapDefinition map, PreparationTrace trace,
            NavigationCompileSource source) {
        return submitOwned(key, level, map, trace, source, null);
    }

    public Handle submitOwned(AcousticCompilationKey key, ServerLevel level, MapDefinition map, PreparationTrace trace,
            NavigationCompileSource source, AcousticSnapshotCapture.Columns columns) {
        return submitOwned(key, level, map, trace, source, columns, null);
    }

    public Handle submitOwned(AcousticCompilationKey key, ServerLevel level, MapDefinition map, PreparationTrace trace,
            NavigationCompileSource source, AcousticSnapshotCapture.Columns columns,
            java.util.function.Supplier<CompletableFuture<Void>> beforeCompile) {
        return submitOwned(key, level, map, trace, source, columns, beforeCompile, null);
    }

    public Handle submitOwned(AcousticCompilationKey key, ServerLevel level, MapDefinition map, PreparationTrace trace,
            NavigationCompileSource source, AcousticSnapshotCapture.Columns columns,
            java.util.function.Supplier<CompletableFuture<Void>> beforeCompile,
            java.util.concurrent.Callable<AcousticTopology> retainedAcoustics) {
        boolean publication = key.purpose() == AcousticCompilationKey.Purpose.PUBLICATION;
        if (retainedAcoustics != null && (!publication || source == null || !source.hasAuthoredIntent()))
            throw new IllegalArgumentException("Navigation-only compilation requires a pinned publication source");
        return submitOwned(key, () -> new AcousticCompilationJob(level, map, worker, publication
            ? net.methanium.veiled.map.publication.PublicationProfile.forKind(map.kind()).navigationMode(navigationMode)
            : net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.DISABLED, captureWriter)
            .cleanupAdmission(cleanupAdmission)
            .captureColumns(columns)
            .beforeCompile(beforeCompile)
            .captureCredits(captureCredits)
            .partitions(partitions)
            .trace(trace)
            .stageNavigation(staging, source)
            .stageAcoustics(acousticStaging, retainedAcoustics)
            .validateForPublication(publication));
    }

    CompletableFuture<MapCompilationResult> submit(AcousticCompilationKey key, java.util.function.Supplier<AcousticCompilationJob> factory) {
        return submitOwned(key, factory).completion();
    }
    private Handle submitOwned(AcousticCompilationKey key, java.util.function.Supplier<AcousticCompilationJob> factory) {
        var cached = cachedOwned(key);
        if (cached.isPresent()) return cached.get();
        AcousticCompilationJob existing = jobs.get(key);
        if (existing != null) {
            if (key.purpose() == AcousticCompilationKey.Purpose.PUBLICATION) throw new IllegalStateException("Publication compilation already owned");
            return new Handle(existing.future().copy(), existing.workerFinished(), existing.ownershipSettled());
        }
        AcousticCompilationJob job = factory.get();
        jobs.put(key, job);
        Veiled.LOGGER.info("Acoustic compilation created {} {}", key, job.progress());
        boolean publication = key.purpose() == AcousticCompilationKey.Purpose.PUBLICATION;
        var delivery = new CompletableFuture<MapCompilationResult>();
        job.future().whenComplete((result, failure) -> {
            try {
                jobs.remove(key, job);
                if (failure == null) {
                    boolean superseded = cache.keySet().stream().anyMatch(old -> old.runtimeId().equals(key.runtimeId())
                        && (old.definitionRevision() > key.definitionRevision() || old.worldRevision() > key.worldRevision()));
                    if (!superseded && !publication && result.topology().stagedAcoustics() == null) {
                        cache.keySet().removeIf(old -> old.runtimeId().equals(key.runtimeId()));
                        cache.put(key, new Cached(result, job.workerFinished(), job.ownershipSettled()));
                    }
                    if (publication && !delivery.complete(result)) job.discardOnWorker(result);
                    Veiled.LOGGER.info("Acoustic compilation completed {} {}", key, job.progress());
                } else {
                    if (job.phase() == AcousticCompilationJob.Phase.CANCELLED)
                        Veiled.LOGGER.info("Acoustic compilation cancelled {} {}", key, job.progress());
                    else Veiled.LOGGER.error("Acoustic compilation failed {} {}", key, job.progress(), failure);
                    if (publication) delivery.completeExceptionally(failure);
                }
                job.finishDelivery(null);
            } catch (RuntimeException | Error cleanupFailure) {
                delivery.completeExceptionally(cleanupFailure);
                job.finishDelivery(cleanupFailure);
            }
        });
        return new Handle(publication ? delivery : job.future().copy(), job.workerFinished(), job.ownershipSettled());
    }

    public void tick() {
        tick(AcousticScanMode.BUDGETED);
    }

    public void tick(AcousticScanMode mode) {
        tick(mode, budget.scanNanosPerTick());
    }

    public void tick(AcousticScanMode mode, long tickHeadroomNanos) {
        var active = List.copyOf(jobs.values());
        // Poll every worker even when another job consumed the capture allowance.
        for (var job : active) job.poll();
        if (active.isEmpty()) return;
        int first = Math.floorMod(rotation++, active.size());
        long remaining = ((budget.maxScanCells() + 4095L) / 4096L) * 4096L;
        long captureNanos = Math.min(budget.scanNanosPerTick(), tickHeadroomNanos);
        long started = System.nanoTime();
        for (int i = 0; i < active.size(); i++) {
            var job = active.get((first + i) % active.size());
            if (job.phase() != AcousticCompilationJob.Phase.SCANNING) continue;
            if (mode == AcousticScanMode.FAST_BLOCKING) {
                job.step(new AcousticCompilationBudget(Integer.MAX_VALUE, Long.MAX_VALUE));
                continue;
            }
            long nanos = captureNanos - (System.nanoTime() - started);
            if (remaining <= 0 || nanos <= 0) {
                job.noteTickPressure();
                continue;
            }
            long before = job.capturedWork();
            job.step(new AcousticCompilationBudget((int) Math.min(Integer.MAX_VALUE, remaining), nanos));
            remaining -= job.capturedWork() - before;
        }
    }

    public void pollPublications() {
        for (var entry : List.copyOf(jobs.entrySet())) {
            if (entry.getKey().purpose() == AcousticCompilationKey.Purpose.PUBLICATION) entry.getValue().poll();
        }
    }

    public void invalidateRuntime(String runtimeId) {
        invalidateRuntime(runtimeId, false);
    }

    public void invalidateRuntimeGeometry(String runtimeId) {
        invalidateRuntime(runtimeId, true);
    }

    private void invalidateRuntime(String runtimeId, boolean keepIndependentCaptures) {
        for (var entry : List.copyOf(jobs.entrySet())) {
            var job = entry.getValue();
            if (entry.getKey().runtimeId().equals(runtimeId) && !(keepIndependentCaptures && job.hasIndependentCapture())) job.cancel();
        }
        cache.keySet().removeIf(key -> key.runtimeId().equals(runtimeId));
    }
}

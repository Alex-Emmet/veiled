package net.methanium.veiled.acoustic;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.MapDefinition;
import net.minecraft.server.level.ServerLevel;

public final class AcousticCompilationCoordinator {
    private final AcousticCompilationBudget budget;
    private final java.util.concurrent.Executor worker;
    private final Map<AcousticCompilationKey, AcousticCompilationJob> jobs = new LinkedHashMap<>();
    private final Map<AcousticCompilationKey, AcousticTopology> cache = new HashMap<>();

    public AcousticCompilationCoordinator(AcousticCompilationBudget budget) {
        this(budget, java.util.concurrent.ForkJoinPool.commonPool());
    }
    public AcousticCompilationCoordinator(AcousticCompilationBudget budget, java.util.concurrent.Executor worker) {
        this.budget = budget;
        this.worker = worker;
    }
    public Optional<AcousticCompilationProgress> progress(AcousticCompilationKey key) {
        var job = jobs.get(key);
        return job == null ? Optional.empty() : Optional.of(job.progress());
    }
    public int jobCount() { return jobs.size(); }
    public int cacheCount() { return cache.size(); }
    public Optional<AcousticTopology> cached(AcousticCompilationKey key) { return Optional.ofNullable(cache.get(key)); }

    public CompletableFuture<AcousticTopology> submit(AcousticCompilationKey key, ServerLevel level, MapDefinition map) {
        return submit(key, () -> new AcousticCompilationJob(level, map, worker));
    }

    CompletableFuture<AcousticTopology> submit(AcousticCompilationKey key, java.util.function.Supplier<AcousticCompilationJob> factory) {
        AcousticTopology cached = cache.get(key);
        if (cached != null) return CompletableFuture.completedFuture(cached);
        AcousticCompilationJob existing = jobs.get(key);
        if (existing != null) return existing.future();
        AcousticCompilationJob job = factory.get();
        jobs.put(key, job);
        Veiled.LOGGER.info("Acoustic compilation created {} {}", key, job.progress());
        job.future().whenComplete((topology, failure) -> {
            jobs.remove(key, job);
            if (failure == null) {
                boolean superseded = cache.keySet().stream().anyMatch(old -> old.runtimeId().equals(key.runtimeId())
                    && (old.definitionRevision() > key.definitionRevision() || old.worldRevision() > key.worldRevision()));
                if (!superseded) {
                    cache.keySet().removeIf(old -> old.runtimeId().equals(key.runtimeId()));
                    cache.put(key, topology);
                }
                Veiled.LOGGER.info("Acoustic compilation completed {} {}", key, job.progress());
            } else if (job.phase() == AcousticCompilationJob.Phase.CANCELLED) {
                Veiled.LOGGER.info("Acoustic compilation cancelled {} {}", key, job.progress());
            } else Veiled.LOGGER.error("Acoustic compilation failed {} {}", key, job.progress(), failure);
        });
        return job.future();
    }

    public void tick() {
        tick(AcousticScanMode.BUDGETED);
    }

    public void tick(AcousticScanMode mode) {
        var activeBudget = mode == AcousticScanMode.FAST_BLOCKING
            ? new AcousticCompilationBudget(Integer.MAX_VALUE, Long.MAX_VALUE) : budget;
        for (AcousticCompilationJob job : List.copyOf(jobs.values())) job.step(activeBudget);
    }

    public void invalidateRuntime(String runtimeId) {
        for (var entry : List.copyOf(jobs.entrySet())) {
            if (entry.getKey().runtimeId().equals(runtimeId)) entry.getValue().cancel();
        }
        cache.keySet().removeIf(key -> key.runtimeId().equals(runtimeId));
    }
}

package net.methanium.veiled.infrastructure.acoustic.search;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.*;
import java.util.function.Consumer;
import net.methanium.veiled.debug.performance.*;

/** Owner-thread pending state; workers see detached requests only. Cancellation also invalidates queued completions. */
public final class AcousticFieldScheduler {
    private final Executor worker, owner;
    private static final class PendingJob {
        final long generation;
        FutureTask<Void> task;
        PendingJob(long generation) { this.generation = generation; }
    }
    private final Map<AcousticFieldKey, PendingJob> pending = new HashMap<>();
    private final Consumer<AcousticFieldResult> completed;
    private final Consumer<Exception> failed;
    private long generation;
    private final String metricOwner = java.util.UUID.randomUUID().toString();
    private boolean released;
    public AcousticFieldScheduler(Executor worker, Executor owner, Consumer<AcousticFieldResult> completed, Consumer<Exception> failed) {
        this.worker = worker; this.owner = owner; this.completed = completed; this.failed = failed;
    }
    public int pendingCount() { return pending.size(); }
    private void reportPending() { net.methanium.veiled.debug.performance.PerformanceRegistry.shared.gauge(
        net.methanium.veiled.debug.performance.PerformanceGauge.ACOUSTIC_FIELDS_PENDING, metricOwner, pending.size()); }
    public void request(AcousticFieldRequest request) {
        if (released || pending.containsKey(request.key())) return;
        var job = new PendingJob(generation);
        long submitted = System.nanoTime();
        var task = new FutureTask<Void>(() -> {
            try {
                PerformanceRegistry.shared.recordQueueWait(PerformanceStage.ACOUSTIC_RUNTIME_SEARCH, System.nanoTime() - submitted);
                var key = request.key();
                var field = new IndexedAcousticPathfinder().search(request.grid(), request.traversal(), key.sourceIndex(), key.medium(), key.mode(), key.profile(), key.maxCost());
                owner.execute(() -> {
                    if (!claim(key, job)) return;
                    PerformanceRegistry.shared.recordWall(PerformanceStage.ACOUSTIC_RUNTIME_SEARCH, System.nanoTime() - submitted);
                    completed.accept(new AcousticFieldResult(key, field));
                });
            } catch (Exception failure) {
                owner.execute(() -> {
                    if (!claim(request.key(), job)) return;
                    failed.accept(failure);
                });
            }
            return null;
        });
        job.task = task;
        pending.put(request.key(), job);
        reportPending();
        try { worker.execute(task); }
        catch (RejectedExecutionException failure) {
            pending.remove(request.key(), job);
            reportPending();
            PerformanceRegistry.shared.add(PerformanceCounter.ACOUSTIC_WORKER_REJECTIONS, 1);
            failed.accept(failure);
        }
    }
    private boolean claim(AcousticFieldKey key, PendingJob job) {
        if (released || generation != job.generation || !pending.remove(key, job)) return false;
        reportPending();
        return true;
    }
    public void retainOnly(java.util.Set<AcousticFieldKey> wanted) {
        var iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (wanted.contains(entry.getKey())) continue;
            var task = entry.getValue().task;
            iterator.remove();
            task.cancel(true);
            if (worker instanceof ThreadPoolExecutor pool) pool.remove(task);
        }
        reportPending();
    }
    public void cancelPending() {
        generation++;
        for (var job : pending.values()) {
            var task = job.task;
            task.cancel(true);
            if (worker instanceof ThreadPoolExecutor pool) pool.remove(task);
        }
        pending.clear();
        reportPending();
    }
    public void release() { released = true; cancelPending(); }
}

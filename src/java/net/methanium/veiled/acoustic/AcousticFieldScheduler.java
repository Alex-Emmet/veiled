package net.methanium.veiled.acoustic;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.*;
import java.util.function.Consumer;
import net.methanium.veiled.debug.performance.*;

/** Owner-thread pending state; workers see detached requests only. Cancellation also invalidates queued completions. */
public final class AcousticFieldScheduler {
    private final Executor worker, owner;
    private final Map<AcousticFieldKey, FutureTask<Void>> pending = new HashMap<>();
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
        long expected = generation, submitted = System.nanoTime();
        var task = new FutureTask<Void>(() -> {
            try {
                PerformanceRegistry.shared.recordQueueWait(PerformanceStage.ACOUSTIC_RUNTIME_SEARCH, System.nanoTime() - submitted);
                var key = request.key();
                var field = new IndexedAcousticPathfinder().search(request.grid(), request.traversal(), key.sourceIndex(), key.medium(), key.mode());
                owner.execute(() -> {
                    if (released || generation != expected) return;
                    pending.remove(key);
                    reportPending();
                    PerformanceRegistry.shared.recordWall(PerformanceStage.ACOUSTIC_RUNTIME_SEARCH, System.nanoTime() - submitted);
                    completed.accept(new AcousticFieldResult(key, field));
                });
            } catch (Exception failure) {
                owner.execute(() -> {
                    if (released || generation != expected) return;
                    pending.remove(request.key()); reportPending(); failed.accept(failure);
                });
            }
            return null;
        });
        pending.put(request.key(), task);
        reportPending();
        try { worker.execute(task); }
        catch (RejectedExecutionException failure) {
            pending.remove(request.key());
            reportPending();
            PerformanceRegistry.shared.add(PerformanceCounter.ACOUSTIC_WORKER_REJECTIONS, 1);
            failed.accept(failure);
        }
    }
    public void cancelPending() {
        generation++;
        for (var task : pending.values()) {
            task.cancel(true);
            if (worker instanceof ThreadPoolExecutor pool) pool.remove(task);
        }
        pending.clear();
        reportPending();
    }
    public void release() { released = true; cancelPending(); }
}

package net.methanium.veiled.world;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

public final class WorldIoExecutor implements AutoCloseable {
    private final ExecutorService executor;
    public WorldIoExecutor() { this("Veiled-World-IO", 64); }
    public WorldIoExecutor(String name, int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("Queue capacity must be positive");
        executor = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
            new java.util.concurrent.ArrayBlockingQueue<>(capacity), task -> {
                Thread thread = new Thread(task, name);
                thread.setDaemon(true);
                return thread;
            }, new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    }
    private final java.util.Set<CompletableFuture<?>> pending = new java.util.HashSet<>();
    private boolean accepting = true;

    public synchronized <T> CompletableFuture<T> supply(Callable<T> operation) {
        if (!accepting) return CompletableFuture.failedFuture(new java.util.concurrent.RejectedExecutionException("World I/O is draining"));
        var future = new CompletableFuture<T>();
        pending.add(future);
        try { executor.execute(() -> {
            try { future.complete(operation.call()); }
            catch (Throwable failure) { future.completeExceptionally(failure); }
            finally { synchronized (this) { pending.remove(future); } }
        }); } catch (java.util.concurrent.RejectedExecutionException failure) {
            pending.remove(future);
            future.completeExceptionally(failure);
        }
        return future;
    }

    public <T> CompletableFuture<T> supplyTimed(net.methanium.veiled.debug.performance.PerformanceStage stage,
            Callable<T> operation) {
        long submitted = System.nanoTime();
        var future = supply(() -> {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordQueueWait(stage, System.nanoTime() - submitted);
            return net.methanium.veiled.debug.performance.PerformanceTimer.measure(stage, operation);
        });
        future.whenComplete((ignored, failure) -> net.methanium.veiled.debug.performance.PerformanceRegistry.shared
            .recordWall(stage, System.nanoTime() - submitted));
        return future;
    }

    public CompletableFuture<Void> runTimed(net.methanium.veiled.debug.performance.PerformanceStage stage, ThrowingRunnable operation) {
        return supplyTimed(stage, () -> { operation.run(); return null; });
    }

    public CompletableFuture<Void> run(ThrowingRunnable operation) {
        return supply(() -> { operation.run(); return null; });
    }

    public synchronized CompletableFuture<Void> drain() {
        accepting = false;
        executor.shutdown();
        return CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new));
    }

    /** Emergency shutdown settles queued futures too, rather than leaving callers waiting forever. */
    public synchronized void terminate() {
        accepting = false;
        executor.shutdownNow();
        var failure = new java.util.concurrent.CancellationException("World I/O terminated");
        for (var future : java.util.List.copyOf(pending)) future.completeExceptionally(failure);
        pending.clear();
    }

    @Override public void close() { drain(); }

    @FunctionalInterface public interface ThrowingRunnable { void run() throws Exception; }
}

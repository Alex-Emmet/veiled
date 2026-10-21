package net.methanium.veiled.world;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class WorldIoExecutor implements AutoCloseable {
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Veiled-World-IO");
        thread.setDaemon(true);
        return thread;
    });
    private final java.util.Set<CompletableFuture<?>> pending = new java.util.HashSet<>();
    private boolean accepting = true;

    public synchronized <T> CompletableFuture<T> supply(Callable<T> operation) {
        if (!accepting) return CompletableFuture.failedFuture(new java.util.concurrent.RejectedExecutionException("World I/O is draining"));
        var future = new CompletableFuture<T>();
        pending.add(future);
        executor.execute(() -> {
            try { future.complete(operation.call()); }
            catch (Throwable failure) { future.completeExceptionally(failure); }
            finally { synchronized (this) { pending.remove(future); } }
        });
        return future;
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
    }

    @Override public void close() { drain(); }

    @FunctionalInterface public interface ThrowingRunnable { void run() throws Exception; }
}

package net.methanium.veiled.world;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class WorldIoExecutor implements AutoCloseable {
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Veiled-World-IO");
        thread.setDaemon(true);
        return thread;
    });

    public <T> CompletableFuture<T> supply(Callable<T> operation) {
        return CompletableFuture.supplyAsync(() -> {
            try { return operation.call(); }
            catch (RuntimeException | Error failure) { throw failure; }
            catch (Exception failure) { throw new CompletionException(failure); }
        }, executor);
    }

    public CompletableFuture<Void> run(ThrowingRunnable operation) {
        return supply(() -> { operation.run(); return null; });
    }

    @Override public void close() { executor.shutdownNow(); }

    @FunctionalInterface public interface ThrowingRunnable { void run() throws Exception; }
}

package net.methanium.veiled.infrastructure.navigation.search;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

public final class NavigationWorkLeases {
    @FunctionalInterface
    public interface Cleanup { void close() throws IOException; }

    private final Cleanup cleanup;
    private CompletableFuture<Void> attempt;
    private Executor disposal;
    private int leases;
    private boolean retiring;

    public NavigationWorkLeases(Cleanup cleanup) {
        this.cleanup = cleanup;
    }

    public synchronized Runnable retain() {
        if (retiring) throw new IllegalStateException("Navigation planner retired");
        leases++;
        var held = new AtomicBoolean(true);
        return () -> {
            if (held.getAndSet(false)) release();
        };
    }

    public CompletableFuture<Void> retire() {
        return retire(Runnable::run);
    }

    public CompletableFuture<Void> retire(Executor executor) {
        CompletableFuture<Void> ready;
        boolean start;
        synchronized (this) {
            retiring = true;
            if (attempt != null && !attempt.isCompletedExceptionally()) return attempt.copy();
            disposal = executor;
            ready = attempt = new CompletableFuture<>();
            start = leases == 0;
        }
        if (start) submit(executor, ready);
        return ready.copy();
    }

    private void release() {
        Executor executor;
        CompletableFuture<Void> ready;
        synchronized (this) {
            if (--leases != 0 || !retiring) return;
            executor = disposal;
            ready = attempt;
        }
        submit(executor, ready);
    }

    private void submit(Executor executor, CompletableFuture<Void> ready) {
        Runnable operation = () -> {
            try {
                cleanup.close();
                ready.complete(null);
            } catch (IOException | RuntimeException | LinkageError failure) {
                ready.completeExceptionally(failure);
            }
        };
        try {
            executor.execute(operation);
        } catch (RuntimeException failure) {
            ready.completeExceptionally(failure);
        }
    }
}

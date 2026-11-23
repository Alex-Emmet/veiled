package net.methanium.veiled.infrastructure.navigation.search;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

public final class NavigationWorkLeases {
    @FunctionalInterface
    public interface Cleanup { void close() throws IOException; }

    private final Cleanup cleanup;
    private final CompletableFuture<Void> settled = new CompletableFuture<>();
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

    public synchronized CompletableFuture<Void> retire() {
        if (!retiring) {
            retiring = true;
            if (leases == 0) close();
        }
        return settled.copy();
    }

    private synchronized void release() {
        if (--leases == 0 && retiring) close();
    }

    private void close() {
        try {
            cleanup.close();
            settled.complete(null);
        } catch (IOException | RuntimeException failure) {
            settled.completeExceptionally(failure);
        }
    }
}

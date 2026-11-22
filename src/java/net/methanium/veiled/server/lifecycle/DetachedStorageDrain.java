package net.methanium.veiled.server.lifecycle;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Executor;

public final class DetachedStorageDrain {
    private static final Executor CLEANUP = Executors.newSingleThreadExecutor(operation -> {
        var worker = new Thread(operation, "Veiled-Detached-Storage");
        worker.setDaemon(true);
        return worker;
    });

    private final String resource;
    private final CompletableFuture<Void> settled;

    public DetachedStorageDrain(String resource, CompletableFuture<Void> settled) {
        this.resource = Objects.requireNonNull(resource);
        this.settled = Objects.requireNonNull(settled);
    }

    public static DetachedStorageDrain releaseAfter(String resource, CompletableFuture<Void> dependencies,
            AutoCloseable owned) {
        Objects.requireNonNull(owned);
        return new DetachedStorageDrain(resource, dependencies.thenRunAsync(() -> {
            try {
                owned.close();
            } catch (Exception failure) {
                throw new CompletionException(failure);
            }
        }, CLEANUP));
    }

    public CompletableFuture<Void> settled() { return settled.copy(); }

    public DrainOutcome current() {
        if (!settled.isDone()) return DrainOutcome.retained(resource, "Detached storage is still owned");
        try {
            settled.join();
        } catch (RuntimeException failure) {
            return DrainOutcome.failed(resource, failure);
        }
        return DrainOutcome.settled(resource);
    }
}

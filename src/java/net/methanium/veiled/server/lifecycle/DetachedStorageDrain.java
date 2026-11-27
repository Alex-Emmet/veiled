package net.methanium.veiled.server.lifecycle;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public final class DetachedStorageDrain {
    private static final Executor CLEANUP = Executors.newFixedThreadPool(2,
        Thread.ofPlatform().daemon().name("Veiled-Detached-Release-", 0).factory());

    private final String resource;
    private final CompletableFuture<Void> settled;
    private final Supplier<String> pendingReason;

    public DetachedStorageDrain(String resource, CompletableFuture<Void> settled) {
        this(resource, settled, () -> "Detached storage is still owned");
    }

    private DetachedStorageDrain(String resource, CompletableFuture<Void> settled, Supplier<String> pendingReason) {
        this.resource = Objects.requireNonNull(resource);
        this.settled = Objects.requireNonNull(settled);
        this.pendingReason = pendingReason;
    }

    public static DetachedStorageDrain releaseAfter(String resource, CompletableFuture<Void> dependencies,
            AutoCloseable owned) {
        Objects.requireNonNull(owned);
        var phase = new AtomicReference<>("Waiting for dependent work");
        var settled = dependencies.thenCompose(ignored -> {
            phase.set("Resource release is queued");
            return CompletableFuture.runAsync(() -> {
                phase.set("Resource release is running");
                try {
                    owned.close();
                } catch (Exception failure) {
                    throw new CompletionException(failure);
                }
            }, CLEANUP);
        });
        return new DetachedStorageDrain(resource, settled, phase::get);
    }

    public CompletableFuture<Void> settled() { return settled.copy(); }

    public DrainOutcome current() {
        if (!settled.isDone()) return DrainOutcome.retained(resource, pendingReason.get());
        try {
            settled.join();
        } catch (RuntimeException failure) {
            return DrainOutcome.failed(resource, failure);
        }
        return DrainOutcome.settled(resource);
    }
}

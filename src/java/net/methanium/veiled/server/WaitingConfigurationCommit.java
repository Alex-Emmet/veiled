package net.methanium.veiled.server;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class WaitingConfigurationCommit {
    interface HostedCommit {
        CompletableFuture<Void> commit(WaitingConfig candidate, UUID operation, String digest);
        CompletableFuture<Void> verify();
    }

    private final java.util.function.Supplier<ConfigStore> store;
    private final Runnable requireWaiting;
    private final Consumer<WaitingConfig> validate;
    private final Runnable invalidate;
    private final Consumer<java.util.function.BooleanSupplier> managedBlock;
    private final HostedCommit hosted;
    private final WorldIoExecutor storage = new WorldIoExecutor("Veiled-Waiting-Storage", 1);
    private record PendingWrite(CompletableFuture<WaitingConfig> io, CompletableFuture<Void> completion) {}
    private PendingWrite pendingWrite;
    private WaitingConfig config;
    private long revision;

    WaitingConfigurationCommit(java.util.function.Supplier<ConfigStore> store, Runnable requireWaiting, Consumer<WaitingConfig> validate,
            Runnable invalidate, Consumer<java.util.function.BooleanSupplier> managedBlock,
            HostedCommit hosted) {
        this.store = store;
        this.requireWaiting = requireWaiting;
        this.validate = validate;
        this.invalidate = invalidate;
        this.managedBlock = managedBlock;
        this.hosted = hosted;
    }

    WaitingConfig config() { return config; }
    long revision() { return revision; }
    boolean saving() { return pendingWrite != null; }

    void initialize(WaitingConfig config, long revision) {
        this.config = config;
        this.revision = revision;
    }

    void adopt(WaitingConfig config, long revision) {
        initialize(config, revision);
        invalidate.run();
    }

    CompletableFuture<Void> commit(WaitingConfig candidate, UUID operation, String digest) {
        requireWaiting.run();
        if (candidate.equals(config)) return CompletableFuture.completedFuture(null);
        validate.accept(candidate);
        var route = hosted;
        if (route != null) return route.commit(candidate, operation, digest);
        return submit(() -> { store.get().saveWaiting(candidate); return candidate; });
    }

    CompletableFuture<Void> reload() {
        requireWaiting.run();
        var route = hosted;
        return route == null ? submit(() -> store.get().loadWaiting()) : route.verify();
    }

    void save() {
        requireWaiting.run();
        validate.accept(config);
        var route = hosted;
        if (route != null) { route.verify(); return; }
        var current = config;
        submit(() -> { store.get().saveWaiting(current); return current; });
    }

    private CompletableFuture<Void> submit(Callable<WaitingConfig> operation) {
        var io = storage.supply(operation);
        var completion = new CompletableFuture<Void>();
        pendingWrite = new PendingWrite(io, completion);
        return completion;
    }

    void tick() {
        var pending = pendingWrite;
        if (pending == null || !pending.io().isDone()) return;
        pendingWrite = null;
        try {
            var candidate = pending.io().join();
            validate.accept(candidate);
            if (!candidate.equals(config)) {
                config = candidate;
                revision++;
                invalidate.run();
            }
            pending.completion().complete(null);
        } catch (RuntimeException failure) { pending.completion().completeExceptionally(failure); }
    }

    void close() {
        var drained = storage.drain();
        managedBlock.accept(drained::isDone);
        drained.join();
        tick();
    }

    void replaceForTest(WaitingConfig candidate) {
        config = candidate;
        revision++;
        invalidate.run();
    }
}

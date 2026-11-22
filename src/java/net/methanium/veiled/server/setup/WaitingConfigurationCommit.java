package net.methanium.veiled.server.setup;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.persistence.DedicatedWaitingConfigStore;
import net.methanium.veiled.config.persistence.WaitingConfigurationDocument;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore.Attempt;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore.Snapshot;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.runtime.VeiledOperationException;

public final class WaitingConfigurationCommit {
    private static final System.Logger LOGGER = System.getLogger(WaitingConfigurationCommit.class.getName());
    public static final String STORAGE_UNCERTAIN = "error.veiled.config.storage_uncertain";

    public interface HostedCommit {
        public CompletableFuture<Void> commit(WaitingConfig candidate, UUID operation, String digest);
        CompletableFuture<Void> verify();
    }

    private final DedicatedWaitingConfigStore store;
    private final Runnable requireWaiting;
    private final Runnable requireWaitingState;
    private final Consumer<WaitingConfig> validate;
    private final Consumer<WaitingConfig> validatePersisted;
    private final Runnable invalidate;
    private final Consumer<BooleanSupplier> managedBlock;
    private final HostedCommit hosted;
    private final WorldIoExecutor storage = new WorldIoExecutor("Veiled-Waiting-Storage", 1);
    private record PendingWrite(CompletableFuture<Void> workerFinished, Runnable apply) {}
    private PendingWrite pendingWrite;
    private Optional<Snapshot<WaitingConfigurationDocument>> persisted = Optional.empty();
    private Attempt<WaitingConfigurationDocument> unresolved;
    private WaitingConfigurationDocument defaults;
    private WaitingConfig config;
    private long revision;

    public WaitingConfigurationCommit(DedicatedWaitingConfigStore store, Runnable requireWaiting, Runnable requireWaitingState,
            Consumer<WaitingConfig> validate, Consumer<WaitingConfig> validatePersisted, Runnable invalidate,
            Consumer<BooleanSupplier> managedBlock, HostedCommit hosted) {
        this.store = store;
        this.requireWaiting = requireWaiting;
        this.requireWaitingState = requireWaitingState;
        this.validate = validate;
        this.validatePersisted = validatePersisted;
        this.invalidate = invalidate;
        this.managedBlock = managedBlock;
        this.hosted = hosted;
    }

    public WaitingConfig config() { return config; }
    public long revision() { return revision; }
    public boolean saving() { return pendingWrite != null; }
    public boolean uncertain() { return unresolved != null; }
    public boolean blocked() { return saving() || uncertain(); }

    public Optional<WaitingConfigurationDocument> persistedOperation(UUID operationId) {
        return persisted.map(Snapshot::value).filter(document -> operationId.equals(document.operationId()));
    }

    public void initialize(Optional<Snapshot<WaitingConfigurationDocument>> snapshot) {
        persisted = snapshot;
        defaults = DedicatedWaitingConfigStore.defaults();
        var current = snapshot.map(Snapshot::value).orElse(defaults);
        config = current.config();
        revision = current.revision();
    }

    public void initializeHosted(WaitingConfig config, long revision) {
        this.config = config;
        this.revision = revision;
    }

    public void adoptHosted(WaitingConfig config, long revision) {
        initializeHosted(config, revision);
        invalidate.run();
    }

    public CompletableFuture<Void> commit(WaitingConfig candidate, UUID operation, String digest) {
        requireWaiting.run();
        if (operation != null) {
            var replay = persistedOperation(operation);
            if (replay.isPresent()) {
                return Objects.equals(digest, replay.orElseThrow().operationDigest())
                    ? CompletableFuture.completedFuture(null)
                    : CompletableFuture.failedFuture(VeiledOperationException.translated("error.veiled.setup.operation_reused"));
            }
        }
        if (candidate.equals(config)) return CompletableFuture.completedFuture(null);
        validate.accept(candidate);
        if (hosted != null) return hosted.commit(candidate, operation, digest);

        return write(new WaitingConfigurationDocument(WaitingConfigurationDocument.CURRENT_SCHEMA, UUID.randomUUID(),
            Math.incrementExact(revision), candidate, operation, digest));
    }

    public CompletableFuture<Void> reload() {
        requireWaiting.run();
        if (hosted != null) return hosted.verify();

        var prior = persisted;
        return submit(() -> store.reload(prior), observed -> observed.ifPresent(this::adopt), () -> {});
    }

    public CompletableFuture<Void> save() {
        requireWaiting.run();
        if (hosted != null) return hosted.verify();

        try {
            if (persisted.isPresent() && persisted.orElseThrow().value().config().equals(config)) {
                return submitAttempt(store.prepareVerification(persisted.orElseThrow()), false);
            }
            var document = config.equals(defaults.config()) && revision == defaults.revision()
                ? defaults : new WaitingConfigurationDocument(WaitingConfigurationDocument.CURRENT_SCHEMA,
                    UUID.randomUUID(), revision, config, null, null);
            return write(document);
        } catch (java.io.IOException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    public CompletableFuture<Void> reconcile() {
        requireWaitingState.run();
        if (saving()) throw VeiledOperationException.translated("error.veiled.setup.saving");
        if (unresolved == null) throw VeiledOperationException.translated("error.veiled.config.no_reconciliation");
        return submitAttempt(unresolved, false);
    }

    private CompletableFuture<Void> write(WaitingConfigurationDocument document) {
        try {
            return submitAttempt(store.prepare(persisted, document), true);
        } catch (java.io.IOException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private CompletableFuture<Void> submitAttempt(Attempt<WaitingConfigurationDocument> attempt, boolean replace) {
        boolean recovering = unresolved == attempt;
        return submit(() -> replace ? store.write(attempt) : store.reconcile(attempt), result -> {
            result.warnings().forEach(warning -> LOGGER.log(System.Logger.Level.WARNING, warning.operation(), warning.cause()));
            switch (result) {
                case DurableWriteResult.Committed<Snapshot<WaitingConfigurationDocument>> committed -> {
                    unresolved = null;
                    adopt(committed.value());
                }
                case DurableWriteResult.NotCommitted<Snapshot<WaitingConfigurationDocument>> rejected -> {
                    unresolved = null;
                    if (!recovering) throw new java.util.concurrent.CompletionException(rejected.cause());
                }
                case DurableWriteResult.Unresolved<Snapshot<WaitingConfigurationDocument>> uncertain -> {
                    unresolved = attempt;
                    LOGGER.log(System.Logger.Level.WARNING, "Waiting configuration write is unresolved", uncertain.cause());
                    throw VeiledOperationException.translated(STORAGE_UNCERTAIN);
                }
            }
        }, () -> unresolved = attempt);
    }

    private void adopt(Snapshot<WaitingConfigurationDocument> snapshot) {
        if (persisted.filter(prior -> prior.sha256().equals(snapshot.sha256())).isPresent()) return;
        persisted = Optional.of(snapshot);
        var document = snapshot.value();
        boolean changed = revision != document.revision() || !document.config().equals(config);
        config = document.config();
        revision = document.revision();

        try {
            validatePersisted.accept(config);
        } catch (RuntimeException failure) {
            LOGGER.log(System.Logger.Level.WARNING, "Saved waiting configuration is currently invalid", failure);
        }
        if (changed) {
            try {
                invalidate.run();
            } catch (RuntimeException failure) {
                LOGGER.log(System.Logger.Level.WARNING, "Could not publish committed waiting configuration", failure);
            }
        }
    }

    private <T> CompletableFuture<Void> submit(Callable<T> operation, Consumer<T> apply, Runnable uncertainFailure) {
        if (pendingWrite != null) throw new IllegalStateException("A waiting configuration operation is already pending");
        var io = storage.submit(operation);
        var completion = new CompletableFuture<Void>();
        pendingWrite = new PendingWrite(io.workerFinished(), () -> {
            T value;
            try {
                value = io.completion().join();
            } catch (RuntimeException failure) {
                if (io.admitted()) uncertainFailure.run();
                completion.completeExceptionally(failure);
                return;
            }

            try {
                apply.accept(value);
                completion.complete(null);
            } catch (RuntimeException failure) {
                completion.completeExceptionally(failure);
            }
        });
        return completion;
    }

    public void tick() {
        var pending = pendingWrite;
        if (pending == null || !pending.workerFinished().isDone()) return;
        pendingWrite = null;
        pending.apply().run();
    }

    public CompletableFuture<Void> beginClose() {
        var drained = storage.drain();
        var pending = pendingWrite;
        return pending == null ? drained : CompletableFuture.allOf(drained, pending.workerFinished());
    }

    public void close() {
        var drained = beginClose();
        managedBlock.accept(drained::isDone);
        drained.join();
        tick();
    }

    public void replaceForTest(WaitingConfig candidate) {
        config = candidate;
        revision++;
        invalidate.run();
    }

    public void restoreForTest(WaitingConfig candidate, Optional<Snapshot<WaitingConfigurationDocument>> snapshot) {
        persisted = snapshot;
        unresolved = null;
        replaceForTest(candidate);
    }

}

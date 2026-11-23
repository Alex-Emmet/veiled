package net.methanium.veiled.server.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.persistence.DedicatedWaitingConfigStore;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WaitingConfigurationCommitTest {
    @TempDir Path directory;

    @Test void uncertainReplacementBlocksMutationsAndAdoptsEstablishedRevisionOnce() throws IOException {
        var path = directory.resolve("waiting.json");
        var failDirectory = new AtomicBoolean(true);
        class FailingDirectory implements AtomicDocumentStore.FileOperations {
            private boolean replaced;

            @Override public void atomicReplace(Path staging, Path target) throws IOException {
                AtomicDocumentStore.FileOperations.super.atomicReplace(staging, target);
                replaced |= target.equals(path);
            }

            @Override public void forceDirectory(Path path) throws IOException {
                if (replaced && failDirectory.get()) throw new IOException("directory barrier unavailable");
                AtomicDocumentStore.FileOperations.super.forceDirectory(path);
            }
        }
        var store = new DedicatedWaitingConfigStore(path, new FailingDirectory());
        var invalidations = new AtomicInteger();
        var owner = new AtomicReference<WaitingConfigurationCommit>();
        var commit = new WaitingConfigurationCommit(store, () -> {
            if (owner.get().blocked()) throw VeiledOperationException.translated(WaitingConfigurationCommit.STORAGE_UNCERTAIN);
        }, () -> {}, ignored -> {}, ignored -> {}, invalidations::incrementAndGet, WaitingConfigurationCommitTest::await, null);
        owner.set(commit);
        commit.initialize(Optional.empty());
        var candidate = new WaitingConfig("map", null, null);
        var operation = UUID.randomUUID();

        try {
            var pending = commit.commit(candidate, operation, "a".repeat(64));
            assertTrue(commit.blocked());
            assertEquals(0, commit.revision());
            var failure = assertThrows(CompletionException.class, () -> settle(commit, pending));
            var context = assertInstanceOf(VeiledOperationException.class, failure.getCause());
            assertEquals(Optional.of(WaitingConfigurationCommit.STORAGE_UNCERTAIN), context.translationKey());
            assertTrue(commit.blocked());
            assertTrue(commit.uncertain());
            assertFalse(commit.saving());
            assertEquals(0, commit.revision());
            assertEquals(0, invalidations.get());
            assertThrows(VeiledOperationException.class, commit::reload);
            assertThrows(VeiledOperationException.class, () -> commit.commit(candidate.withMapId("other"), null, null));

            failDirectory.set(false);
            settle(commit, commit.reconcile());
            commit.tick();
            assertFalse(commit.blocked());
            assertEquals(candidate, commit.config());
            assertEquals(1, commit.revision());
            assertEquals(1, invalidations.get());
            assertEquals(store.open().orElseThrow().value(), commit.persistedOperation(operation).orElseThrow());

            settle(commit, commit.save());
            assertEquals(1, commit.revision());
            assertEquals(1, invalidations.get());
        } finally {
            commit.close();
        }
    }

    @Test void hostedAdoptionInstallsConfigurationWithoutPublishing() {
        var store = new DedicatedWaitingConfigStore(directory.resolve("waiting.json"));
        var invalidations = new AtomicInteger();
        var commit = new WaitingConfigurationCommit(store, () -> {}, () -> {}, ignored -> {}, ignored -> {},
            invalidations::incrementAndGet, WaitingConfigurationCommitTest::await, null);
        var candidate = new WaitingConfig("map", null, null);

        try {
            commit.adoptHosted(candidate, 4);
            assertEquals(candidate, commit.config());
            assertEquals(4, commit.revision());
            assertEquals(0, invalidations.get());
        } finally {
            commit.close();
        }
    }

    private static void settle(WaitingConfigurationCommit commit, CompletableFuture<Void> completion) {
        await(() -> {
            commit.tick();
            return completion.isDone();
        });
        completion.join();
    }

    private static void await(BooleanSupplier finished) {
        long timeout = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
        while (!finished.getAsBoolean()) {
            if (System.nanoTime() >= timeout) throw new AssertionError("Waiting configuration worker did not settle");
            Thread.onSpinWait();
        }
    }
}

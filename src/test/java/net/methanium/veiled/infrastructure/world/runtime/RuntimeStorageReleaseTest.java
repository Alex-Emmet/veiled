package net.methanium.veiled.infrastructure.world.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RuntimeStorageReleaseTest {
    @TempDir Path directory;

    @Test
    void recoversDurableQuarantineAfterInterruptedDeletion() throws Exception {
        var runtimeRoot = Files.createDirectory(directory.resolve("runtime"));
        var trashRoot = Files.createDirectory(directory.resolve("trash"));
        var operation = java.util.UUID.randomUUID();
        var target = Files.createDirectory(trashRoot.resolve("match_" + "-" + operation));
        Files.writeString(target.resolve("level.dat"), "unremoved runtime");
        var receipt = Files.writeString(trashRoot.resolve("release-" + operation + ".receipt"),
            "runtime-release-v1\nstorage-closed\nmatch_");

        RuntimeStorageRelease.recover(runtimeRoot, trashRoot);

        assertFalse(Files.exists(target));
        assertFalse(Files.exists(receipt));
    }

    @Test
    void retryAfterQuarantineFailureKeepsCompletedStorageClose() throws Exception {
        Path source = Files.createDirectory(directory.resolve("runtime"));
        Files.writeString(source.resolve("level.dat"), "test");
        Path trash = Files.writeString(directory.resolve("trash"), "blocks directory creation");
        var owner = Thread.currentThread();
        var closes = new AtomicInteger();
        var release = new RuntimeStorageRelease(source, trash, () -> {
            assertNotSame(owner, Thread.currentThread());
            closes.incrementAndGet();
        });

        try (var io = new WorldIoExecutor("runtime-release-test", 1)) {
            var first = release.submit(io);
            first.workerFinished().get(5, TimeUnit.SECONDS);
            var failure = assertThrows(ExecutionException.class, () -> first.completion().get(5, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof IOException);
            assertEquals(1, closes.get());
            assertTrue(Files.exists(source.resolve("level.dat")));

            Files.delete(trash);
            var quarantine = release.submit(io).completion().get(5, TimeUnit.SECONDS);
            assertFalse(Files.exists(source));
            assertEquals(1, closes.get());
            assertTrue(Files.isRegularFile(quarantine.directory().resolve("level.dat")));
            assertTrue(Files.readString(quarantine.receipt()).contains("\nquarantined\n"));
        }
    }

    @Test
    void rejectedStorageReleaseRemainsAvailableForReadmission() throws Exception {
        var source = Files.createDirectory(directory.resolve("runtime"));
        var closes = new AtomicInteger();
        var release = new RuntimeStorageRelease(source, directory.resolve("trash"), closes::incrementAndGet);

        try (var rejecting = new WorldIoExecutor("runtime-release-reject", 1);
                var accepting = new WorldIoExecutor("runtime-release-readmit", 1)) {
            rejecting.drain();
            var rejected = release.submit(rejecting);
            assertFalse(rejected.admitted());
            assertTrue(rejected.workerFinished().isDone());
            assertTrue(Files.isDirectory(source));
            assertEquals(0, closes.get());

            var admitted = release.submit(accepting);
            admitted.workerFinished().get(5, TimeUnit.SECONDS);
            admitted.completion().get(5, TimeUnit.SECONDS);
            assertFalse(Files.exists(source));
            assertEquals(1, closes.get());
        }
    }

    @Test
    void partialDeletionRetriesTheSameQuarantinedDirectory() throws Exception {
        var source = Files.createDirectory(directory.resolve("runtime"));
        Files.writeString(source.resolve("level.dat"), "delete on first attempt");
        Files.writeString(source.resolve("region.mca"), "delete on retry");
        var trash = directory.resolve("trash");
        var closes = new AtomicInteger();
        var attempts = new AtomicInteger();
        var clock = new AtomicLong();
        var release = new RuntimeStorageRelease(source, trash, closes::incrementAndGet);

        try (var io = new WorldIoExecutor("runtime-release-partial-delete", 1)) {
            var disposal = new RuntimeTrashDisposal(directory, trash, io, clock::get, target -> {
                if (attempts.incrementAndGet() == 1) {
                    Files.delete(target.resolve("level.dat"));
                    throw new IOException("Interrupted deletion");
                }
                assertFalse(Files.exists(target.resolve("level.dat")));
                assertTrue(Files.isRegularFile(target.resolve("region.mca")));
                FileTreeOps.deleteTree(target);
            });
            var quarantine = release.submit(io).completion().get(5, TimeUnit.SECONDS);
            var settled = disposal.retain(quarantine);
            assertFalse(Files.exists(source));
            assertEquals(2, entries(trash));
            advanceDisposal(disposal);
            advanceDisposal(disposal);
            assertFalse(settled.isDone());
            assertEquals(1, attempts.get());

            clock.addAndGet(TimeUnit.SECONDS.toNanos(1));
            advanceDisposal(disposal);
            advanceDisposal(disposal);
            assertEquals(RuntimeTrashDisposal.Outcome.DELETED, settled.get(5, TimeUnit.SECONDS));
            assertEquals(1, closes.get());
            assertEquals(2, attempts.get());
            assertEquals(0, entries(trash));
        }
    }

    @Test
    void shutdownDefersRejectedDeletionAndRecoveryLeavesReplacementUntouched() throws Exception {
        var source = Files.createDirectory(directory.resolve("runtime"));
        var trash = directory.resolve("trash");
        try (var releaseIo = new WorldIoExecutor("quarantine-shutdown-test", 1);
                var deletionIo = new WorldIoExecutor("trash-shutdown-test", 1)) {
            var quarantine = quarantine(source, trash, releaseIo);
            var disposal = new RuntimeTrashDisposal(directory, trash, deletionIo, System::nanoTime, FileTreeOps::deleteTree);
            var settled = disposal.retain(quarantine);
            deletionIo.drain();
            advanceDisposal(disposal);
            assertFalse(settled.isDone());

            disposal.deferToRecovery().get(5, TimeUnit.SECONDS);
            assertEquals(RuntimeTrashDisposal.Outcome.DEFERRED_TO_RESTART, settled.get(5, TimeUnit.SECONDS));
            assertTrue(Files.isDirectory(quarantine.directory()));
            assertTrue(Files.isRegularFile(quarantine.receipt()));

            var replacement = Files.createDirectory(source);
            Files.writeString(replacement.resolve("level.dat"), "replacement");
            RuntimeStorageRelease.recover(directory, trash);
            assertEquals("replacement", Files.readString(replacement.resolve("level.dat")));
            assertEquals(0, entries(trash));
        }
    }

    @Test
    void shutdownWaitsForAnAdmittedTrashWorkerBeforeReportingItsOutcome() throws Exception {
        var source = Files.createDirectory(directory.resolve("runtime"));
        var trash = directory.resolve("trash");
        var entered = new CountDownLatch(1);
        var unblock = new CompletableFuture<Void>();
        try (var io = new WorldIoExecutor("trash-drain-test", 1)) {
            var quarantine = quarantine(source, trash, io);
            var disposal = new RuntimeTrashDisposal(directory, trash, io, System::nanoTime, target -> {
                entered.countDown();
                unblock.orTimeout(5, TimeUnit.SECONDS).join();
                FileTreeOps.deleteTree(target);
            });
            var settled = disposal.retain(quarantine);
            disposal.advance(disposalBudget());
            var shutdown = disposal.deferToRecovery();
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                assertFalse(shutdown.isDone());
                assertFalse(settled.isDone());
                assertFalse(RuntimeStorageRelease.workersForRoot(directory).isDone());
            } finally {
                unblock.complete(null);
            }
            shutdown.get(5, TimeUnit.SECONDS);
            assertEquals(RuntimeTrashDisposal.Outcome.DELETED, settled.get(5, TimeUnit.SECONDS));
            assertEquals(0, entries(trash));
        }
    }

    private static RuntimeStorageRelease.Quarantine quarantine(Path source, Path trash, WorldIoExecutor io) throws Exception {
        return new RuntimeStorageRelease(source, trash, () -> {}).submit(io).completion().get(5, TimeUnit.SECONDS);
    }

    @Test
    void uncertainStorageCloseKeepsRuntimeAndBlocksRecovery() throws Exception {
        var root = Files.createDirectory(directory.resolve("runtimes"));
        var source = Files.createDirectory(root.resolve("runtime"));
        var trash = directory.resolve("trash");
        var closes = new AtomicInteger();
        var failure = new IOException("Uncertain storage close");
        var release = new RuntimeStorageRelease(source, trash, () -> {
            if (closes.incrementAndGet() == 1) throw failure;
        });

        try (var io = new WorldIoExecutor("runtime-release-close", 1)) {
            var first = release.submit(io);
            first.workerFinished().get(5, TimeUnit.SECONDS);
            assertSame(failure, assertThrows(ExecutionException.class,
                () -> first.completion().get(5, TimeUnit.SECONDS)).getCause());

            var second = release.submit(io);
            assertFalse(second.admitted());
            assertSame(failure, assertThrows(ExecutionException.class,
                () -> second.completion().get(5, TimeUnit.SECONDS)).getCause());
            assertSame(failure, assertThrows(ExecutionException.class,
                () -> RuntimeStorageRelease.workersForRoot(root).get(5, TimeUnit.SECONDS)).getCause());
            assertEquals(1, closes.get());
            assertTrue(Files.isDirectory(source));
            assertFalse(Files.exists(trash));
        }
    }

    @Test
    void startupRecoveryWaitsForAReleaseWorkerFromThePreviousBackend() throws Exception {
        Path root = Files.createDirectory(directory.resolve("runtimes"));
        Path source = Files.createDirectory(root.resolve("runtime"));
        var entered = new CountDownLatch(1);
        var unblock = new CountDownLatch(1);
        var release = new RuntimeStorageRelease(source, directory.resolve("trash"), () -> {
            entered.countDown();
            if (!unblock.await(5, TimeUnit.SECONDS)) throw new IOException("Test close was not released");
        });

        try (var io = new WorldIoExecutor("runtime-release-handoff-test", 1)) {
            try {
                var work = release.submit(io);
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                var previousWorkers = RuntimeStorageRelease.workersForRoot(root);
                assertFalse(previousWorkers.isDone());
                assertTrue(RuntimeStorageRelease.workersForRoot(directory.resolve("other-runtimes")).isDone());
                assertTrue(Files.exists(source));
                unblock.countDown();
                previousWorkers.get(5, TimeUnit.SECONDS);
                work.completion().get(5, TimeUnit.SECONDS);
                assertFalse(Files.exists(source));
            } finally {
                unblock.countDown();
            }
        }
    }

    private static long entries(Path directory) throws IOException {
        try (var contents = Files.list(directory)) {
            return contents.count();
        }
    }

    private void advanceDisposal(RuntimeTrashDisposal disposal) throws Exception {
        disposal.advance(disposalBudget());
        RuntimeStorageRelease.workersForRoot(directory).get(5, TimeUnit.SECONDS);
    }

    private static WorldWorkBudget disposalBudget() {
        return new WorldWorkBudget(() -> 0, 1, 16, 16);
    }
}

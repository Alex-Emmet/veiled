package net.methanium.veiled.infrastructure.world.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
            release.submit(io).completion().get(5, TimeUnit.SECONDS);
            assertFalse(Files.exists(source));
            assertEquals(1, closes.get());
            try (var contents = Files.list(trash)) {
                assertEquals(0, contents.count());
            }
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
}

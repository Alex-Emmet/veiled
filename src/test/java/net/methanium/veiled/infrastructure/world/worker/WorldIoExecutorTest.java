package net.methanium.veiled.infrastructure.world.worker;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorldIoExecutorTest {
    @Test void cancellableQueuedWorkReleasesCapacityAndRunningWorkRetainsExitReceipt() throws Exception {
        var io = new WorldIoExecutor("test-cancellation", 1);
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var closed = new java.util.concurrent.atomic.AtomicBoolean();
        try {
            var running = io.submitCancellable(() -> {
                started.countDown(); release.await(); return 1;
            }, () -> closed.set(true));
            org.junit.jupiter.api.Assertions.assertTrue(started.await(2, java.util.concurrent.TimeUnit.SECONDS));
            var queued = io.submitCancellable(() -> { throw new AssertionError("cancelled operation ran"); }, () -> {});
            queued.cancel();
            org.junit.jupiter.api.Assertions.assertTrue(queued.workerFinished().isDone());
            var replacement = io.submit(() -> 2);
            org.junit.jupiter.api.Assertions.assertTrue(replacement.admitted());
            running.cancel();
            org.junit.jupiter.api.Assertions.assertTrue(closed.get());
            org.junit.jupiter.api.Assertions.assertTrue(running.completion().isCancelled());
            org.junit.jupiter.api.Assertions.assertFalse(running.workerFinished().isDone());
            release.countDown();
            running.workerFinished().get(2, java.util.concurrent.TimeUnit.SECONDS);
            org.junit.jupiter.api.Assertions.assertEquals(2, replacement.completion().get(2, java.util.concurrent.TimeUnit.SECONDS));
        } finally { release.countDown(); io.terminate(); }
    }

    @Test void nonAdmissionAndWorkerExitHaveSeparateReceipts() throws Exception {
        var executor = new WorldIoExecutor("storage-fixture", 1);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> {
                entered.countDown();
                boolean interrupted = false;
                while (true) {
                    try { release.await(); break; }
                    catch (InterruptedException ignored) { interrupted = true; }
                }
                if (interrupted) Thread.currentThread().interrupt();
                return 1;
            });
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            var queued = executor.submit(() -> 2);
            var rejected = executor.submit(() -> 3);
            assertTrue(first.admitted()); assertTrue(queued.admitted()); assertFalse(rejected.admitted());
            assertTrue(rejected.workerFinished().isDone());
            executor.terminate();
            assertTrue(first.completion().isCompletedExceptionally());
            assertFalse(first.workerFinished().isDone(), "Cancellation was mistaken for physical storage completion");
            assertTrue(queued.workerFinished().isDone());
            var drain = executor.drain();
            assertFalse(drain.isDone());
            release.countDown();
            drain.get(2, TimeUnit.SECONDS);
            assertTrue(first.workerFinished().isDone());
        } finally { release.countDown(); executor.close(); }
    }
}

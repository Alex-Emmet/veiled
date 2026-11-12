package net.methanium.veiled.world;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorldIoExecutorTest {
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

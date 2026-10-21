package net.methanium.veiled.world;

import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class WorldIoExecutorTest {
    @Test
    void gracefulDrainFinishesOwnedJobsAndRejectsNewWork() throws Exception {
        var io = new WorldIoExecutor();
        var release = new CountDownLatch(1);
        try {
            var first = io.supply(() -> { release.await(); return 1; });
            var second = io.supply(() -> 2);
            var drained = io.drain();
            assertFalse(drained.isDone());
            assertTrue(io.run(() -> fail("Rejected job ran")).isCompletedExceptionally());
            release.countDown();
            drained.get(5, TimeUnit.SECONDS);
            assertEquals(1, first.join());
            assertEquals(2, second.join());
        } finally {
            release.countDown();
            io.terminate();
        }
    }

    @Test
    void emergencyTerminationSettlesQueuedFutures() throws Exception {
        var io = new WorldIoExecutor();
        var started = new CountDownLatch(1);
        try {
            var first = io.run(() -> { started.countDown(); new CountDownLatch(1).await(); });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            var queued = io.run(() -> fail("Queued job ran"));
            io.terminate();
            assertTrue(first.isDone());
            assertTrue(queued.isCompletedExceptionally());
        } finally { io.terminate(); }
    }
}

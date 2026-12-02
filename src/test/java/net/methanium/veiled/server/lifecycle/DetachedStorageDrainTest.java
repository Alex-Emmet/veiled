package net.methanium.veiled.server.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class DetachedStorageDrainTest {
    @Test void retriesPhysicalReleaseAfterTheDependencySettles() {
        var dependency = new CompletableFuture<Void>();
        var tasks = new ArrayDeque<Runnable>();
        var closes = new AtomicInteger();
        var drain = DetachedStorageDrain.releaseAfterRetrying("source", dependency, () -> {
            if (closes.incrementAndGet() == 1) throw new IOException("File is busy");
        }, (attempt, delay, unit) -> tasks.add(attempt));

        assertTrue(tasks.isEmpty());
        dependency.complete(null);
        tasks.remove().run();
        assertFalse(drain.settled().isDone());
        assertEquals(1, tasks.size());
        tasks.remove().run();
        assertTrue(drain.current().isSettled());
        assertEquals(2, closes.get());
    }

    @Test void failedDependencyKeepsTheResourceOwned() {
        var tasks = new ArrayDeque<Runnable>();
        var drain = DetachedStorageDrain.releaseAfterRetrying("source",
            CompletableFuture.failedFuture(new IOException("Reader settlement failed")),
            () -> { throw new AssertionError("Resource released despite failed reader settlement"); },
            (attempt, delay, unit) -> tasks.add(attempt));
        assertTrue(tasks.isEmpty());
        assertTrue(drain.settled().isCompletedExceptionally());
    }
}

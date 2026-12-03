package net.methanium.veiled.server.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.RejectedExecutionException;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.infrastructure.lifecycle.ReleaseState;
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

    @Test void primarySaveRetryResumesAfterPartiallyCompletedUnlock() {
        var dependency = new CompletableFuture<Void>();
        var attempts = new ArrayDeque<Runnable>();
        var valid = new java.util.concurrent.atomic.AtomicBoolean(true);
        var unlocks = new AtomicInteger();
        var closes = new AtomicInteger();
        var adapter = new MinecraftPrimarySaveRelease(() -> closes.get() == 0, valid::get, () -> {
            unlocks.incrementAndGet();
            valid.set(false);
            throw new IOException("Unlock invalidated the lock before reporting an error");
        }, closes::incrementAndGet);
        var release = new PrimarySaveRelease(Path.of("save"), adapter, (attempt, delay, unit) -> attempts.add(attempt));

        release.start(dependency);
        release.start(CompletableFuture.completedFuture(null));
        assertTrue(attempts.isEmpty());
        dependency.complete(null);
        var firstAttempt = release.attempt();
        attempts.remove().run();

        assertTrue(firstAttempt.isCompletedExceptionally());
        assertEquals(ReleaseState.RETRYABLE_FAILURE, release.status().state());
        assertFalse(release.settled().isDone());
        assertEquals(1, attempts.size());

        attempts.remove().run();
        assertTrue(release.settled().isDone());
        assertEquals(ReleaseState.RELEASED, release.status().state());
        assertEquals(2, release.status().attempt());
        assertEquals(1, unlocks.get());
        assertEquals(1, closes.get());
    }

    @Test void uncertainPrimaryChannelCloseDoesNotReleaseOwnership() {
        var attempts = new ArrayDeque<Runnable>();
        var valid = new java.util.concurrent.atomic.AtomicBoolean(true);
        var open = new java.util.concurrent.atomic.AtomicBoolean(true);
        var adapter = new MinecraftPrimarySaveRelease(open::get, valid::get, () -> valid.set(false), () -> {
            open.set(false);
            throw new IOException("Native close failed");
        });
        var release = new PrimarySaveRelease(Path.of("save"), adapter, (attempt, delay, unit) -> attempts.add(attempt));
        release.start(CompletableFuture.completedFuture(null));
        attempts.remove().run();

        assertEquals(ReleaseState.BLOCKED, release.status().state());
        assertEquals("close lock channel", release.status().stage());
        assertTrue(release.status().blocker().contains("Native close failed"));
        assertTrue(release.attempt().isCompletedExceptionally());
        assertFalse(release.settled().isDone());
        assertTrue(attempts.isEmpty());
    }

    @Test void dependencyFailureAndExecutorRejectionRetainPrimaryOwnership() {
        var adapter = new MinecraftPrimarySaveRelease(() -> true, () -> true,
            () -> { throw new AssertionError("Unexpected unlock"); },
            () -> { throw new AssertionError("Unexpected channel close"); });
        var dependencyFailure = new PrimarySaveRelease(Path.of("save"), adapter, (attempt, delay, unit) -> {
            throw new AssertionError("Release scheduled despite failed dependency");
        });
        dependencyFailure.start(CompletableFuture.failedFuture(new IOException("Player data retained")));
        assertEquals("dependent storage", dependencyFailure.status().stage());
        assertTrue(dependencyFailure.attempt().isCompletedExceptionally());
        assertFalse(dependencyFailure.settled().isDone());

        var rejection = new PrimarySaveRelease(Path.of("save"), adapter, (attempt, delay, unit) -> {
            throw new RejectedExecutionException("Release executor is unavailable");
        });
        rejection.start(CompletableFuture.completedFuture(null));
        assertEquals("schedule release", rejection.status().stage());
        assertTrue(rejection.attempt().isCompletedExceptionally());
        assertFalse(rejection.settled().isDone());
    }
}

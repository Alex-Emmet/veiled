package net.methanium.veiled.infrastructure.navigation.compilation;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal;
import org.junit.jupiter.api.Test;

class NavigationCompileStepsTest {
    @Test
    void settledResultWaitsForTheContinuationToReturnAfterDeliveringItsValue() throws Exception {
        var delivered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var worker = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var work = new NavigationCompileSteps<Integer>(worker, Runnable::run, () -> {});
            work.cpu(() -> {
                work.complete(7);
                delivered.countDown();
                try {
                    if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("Worker was not released");
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("Interrupted before the navigation continuation was released", failure);
                }
            });
            try {
                assertTrue(delivered.await(5, java.util.concurrent.TimeUnit.SECONDS));
                assertEquals(7, work.result().join());
                assertFalse(work.settledResult().isDone(), "Logical completion must not release a sibling's input lease");
                release.countDown();
                assertEquals(7, work.settledResult().get(5, java.util.concurrent.TimeUnit.SECONDS));
            } finally { release.countDown(); }
        }
    }

    @Test
    void failedCloseRemainsOwnedForTheNextOwnerAttempt() throws IOException {
        var attempts = new AtomicInteger();
        AutoCloseable resource = () -> {
            if (attempts.incrementAndGet() == 1) throw new IOException("injected close failure");
        };
        var work = new NavigationCompileSteps<Void>(Runnable::run, Runnable::run, () -> {});
        work.own(resource);
        assertThrows(IOException.class, () -> work.close(resource));
        work.close(resource);
        work.complete(null);
        assertEquals(2, attempts.get());
        assertTrue(work.result().isDone());
    }

    @Test
    void failedCompilationTransfersOnlyUnfinishedDisposalToItsOwner() throws Exception {
        var retired = new ArrayList<AutoCloseable>();
        var attempts = new AtomicInteger();
        var sibling = new AtomicInteger();
        var work = new NavigationCompileSteps<Void>(Runnable::run, Runnable::run, () -> {}, retired::add);
        work.io(() -> {
            work.own((AutoCloseable) sibling::incrementAndGet);
            work.own((AutoCloseable) () -> {
                if (attempts.incrementAndGet() == 1) throw new IOException("injected close failure");
            });
            throw new IOException("compilation failed");
        });
        assertTrue(work.result().isCompletedExceptionally());
        assertEquals(1, retired.size());
        retired.getFirst().close();
        assertEquals(2, attempts.get());
        assertEquals(1, sibling.get());
        assertTrue(((RetainedDisposal) retired.getFirst()).complete());
    }

    @Test
    void directExecutorsKeepTheirTrampoline() throws IOException {
        var work = new NavigationCompileSteps<Integer>(Runnable::run, Runnable::run, () -> {});
        var count = new AtomicInteger();
        NavigationCompileSteps.Step[] step = new NavigationCompileSteps.Step[1];
        step[0] = () -> {
            if (count.incrementAndGet() == 50_000) work.complete(count.get());
            else work.io(step[0]);
        };
        work.cpu(step[0]);
        assertEquals(50_000, work.synchronousResult());
    }
}

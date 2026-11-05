package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CartographyEditorJobsTest {
    @Test
    void newerTaskSupersedesOlderCompletion() throws Exception {
        var executor = executor(4);
        var jobs = new CartographyEditorJobs(Runnable::run, executor);
        var started = new CountDownLatch(1);
        var completed = new CountDownLatch(1);
        var callbacks = new AtomicInteger();
        try {
            jobs.submit("fill", () -> {
                started.countDown();
                try { new CountDownLatch(1).await(); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                return "stale";
            }, (value, failure) -> callbacks.incrementAndGet());
            assertTrue(started.await(2, TimeUnit.SECONDS));

            jobs.submit("fill", () -> "current", (value, failure) -> {
                assertEquals("current", value);
                completed.countDown();
            });

            assertTrue(completed.await(2, TimeUnit.SECONDS));
            assertEquals(0, callbacks.get());
        } finally {
            jobs.close();
        }
    }

    @Test
    void cancellationInvalidatesCompletion() throws Exception {
        var jobs = new CartographyEditorJobs(Runnable::run, executor(4));
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var callbacks = new AtomicInteger();
        try {
            jobs.submit("fill", () -> {
                started.countDown();
                try { new CountDownLatch(1).await(); }
                catch (InterruptedException expected) { interrupted.countDown(); }
                return null;
            }, (value, failure) -> callbacks.incrementAndGet());
            assertTrue(started.await(2, TimeUnit.SECONDS));
            jobs.cancel("fill");
            assertTrue(interrupted.await(2, TimeUnit.SECONDS));
            assertEquals(0, callbacks.get());
        } finally {
            jobs.close();
        }
    }

    @Test
    void fullQueueReportsRejectedWork() throws Exception {
        var jobs = new CartographyEditorJobs(Runnable::run, executor(1));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var rejected = new CountDownLatch(1);
        try {
            jobs.submit("first", () -> {
                started.countDown();
                try { release.await(); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                return 1;
            }, (value, failure) -> {});
            assertTrue(started.await(2, TimeUnit.SECONDS));
            jobs.submit("second", () -> 2, (value, failure) -> {});
            jobs.submit("third", () -> 3, (value, failure) -> {
                assertInstanceOf(RejectedExecutionException.class, failure);
                rejected.countDown();
            });
            assertTrue(rejected.await(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            jobs.close();
        }
    }

    @Test
    void cancellingQueuedTaskReleasesQueueCapacity() throws Exception {
        var jobs = new CartographyEditorJobs(Runnable::run, executor(1));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var replacement = new CountDownLatch(1);
        var cancelledCallbacks = new AtomicInteger();
        try {
            jobs.submit("blocking", () -> {
                started.countDown();
                try { release.await(); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                return 1;
            }, (value, failure) -> {});
            assertTrue(started.await(2, TimeUnit.SECONDS));
            jobs.submit("queued", () -> 2, (value, failure) -> cancelledCallbacks.incrementAndGet());
            jobs.cancel("queued");
            jobs.submit("replacement", () -> 3, (value, failure) -> replacement.countDown());

            release.countDown();
            assertTrue(replacement.await(2, TimeUnit.SECONDS));
            assertEquals(0, cancelledCallbacks.get());
        } finally {
            release.countDown();
            jobs.close();
        }
    }

    @Test
    void closeInvalidatesCallbackWaitingForClientDispatch() throws Exception {
        var dispatchQueue = new ConcurrentLinkedQueue<Runnable>();
        var dispatched = new CountDownLatch(1);
        var jobs = new CartographyEditorJobs(task -> { dispatchQueue.add(task); dispatched.countDown(); }, executor(1));
        var callbacks = new AtomicInteger();
        jobs.submit("work", () -> 1, (value, failure) -> callbacks.incrementAndGet());
        assertTrue(dispatched.await(2, TimeUnit.SECONDS));
        jobs.close();
        dispatchQueue.remove().run();
        assertEquals(0, callbacks.get());
    }

    private static ThreadPoolExecutor executor(int queueCapacity) {
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(queueCapacity), Thread.ofPlatform().daemon(true).factory(),
            new ThreadPoolExecutor.AbortPolicy());
    }
}

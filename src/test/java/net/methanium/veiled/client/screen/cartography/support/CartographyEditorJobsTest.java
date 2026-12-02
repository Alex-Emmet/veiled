package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.map.cartography.CartographyFixtures;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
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
            submitBlocking(jobs, "first", started, release);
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
            submitBlocking(jobs, "blocking", started, release);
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

    @Test
    void completedValidationAppliesOnlyToTheCurrentDocument() throws Exception {
        var dispatch = new ArrayBlockingQueue<Runnable>(2);
        var changed = new AtomicInteger();
        var current = new AtomicBoolean(true);
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE,
            List.of(CartographyFixtures.page("base"), CartographyFixtures.page("upper")));
        try (var jobs = new CartographyEditorJobs(dispatch::add, executor(1))) {
            var cache = new CartographyValidationCache(jobs, changed::incrementAndGet);
            assertEquals(CartographyValidationCache.Status.PENDING, cache.update("map", 1, book, current::get).status());

            var stale = dispatch.poll(2, TimeUnit.SECONDS);
            assertNotNull(stale);
            current.set(false);
            stale.run();
            assertEquals(0, changed.get());
            assertEquals(CartographyValidationCache.Status.MISSING, cache.update("map", 2, null, current::get).status());

            var pending = cache.update("map", 2, book, () -> true);
            assertEquals(CartographyValidationCache.Status.PENDING, pending.status());
            assertTrue(pending.invalidPages().isEmpty());
            var completed = dispatch.poll(2, TimeUnit.SECONDS);
            assertNotNull(completed);
            completed.run();
            var result = cache.update("map", 2, book, () -> true);
            assertEquals(CartographyValidationCache.Status.READY, result.status());
            assertEquals(Set.of("upper"), result.invalidPages());
            assertEquals(1, changed.get());
        }
    }

    private static ThreadPoolExecutor executor(int queueCapacity) {
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(queueCapacity), Thread.ofPlatform().daemon(true).factory(),
            new ThreadPoolExecutor.AbortPolicy());
    }
    private static void submitBlocking(CartographyEditorJobs jobs, String id,
            CountDownLatch started, CountDownLatch release) throws InterruptedException {
        jobs.submit(id, () -> {
            started.countDown();
            try { release.await(); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            return 1;
        }, (value, failure) -> {});
        assertTrue(started.await(2, TimeUnit.SECONDS));
    }

}

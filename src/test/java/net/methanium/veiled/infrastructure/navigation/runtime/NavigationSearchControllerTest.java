package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class NavigationSearchControllerTest {
    @Test void unreachableSearchIsNotResubmittedUntilRelevantStateChangesAndMissingStartRecovers() {
        var cache = new NavigationSearchCache();
        var target = new net.methanium.veiled.map.model.position.PositionRegion(10, 1, 10, 0, 0, 1);
        var match = UUID.randomUUID();
        var key = new NavigationSearchKey(match, 1, "house", 1, 1, 1, target, 7, 1);
        var position = new net.minecraft.world.phys.Vec3(0, 1, 0);
        cache.remember(key, position, new NavigationSearchResult.Unreachable());
        for (int tick = 0; tick < 100; tick++) assertTrue(cache.blocks(key, position));
        assertFalse(cache.blocks(new NavigationSearchKey(match, 1, key.targetId(), 1, 1, 2, target, 7, key.obstacleRevision()), position));
        assertFalse(cache.blocks(new NavigationSearchKey(match, 1, key.targetId(), 1, 2, 1, target, 7, key.obstacleRevision()), position));
        assertFalse(cache.blocks(new NavigationSearchKey(match, 1, key.targetId(), 1, 1, 1, target, 8, key.obstacleRevision()), position));
        assertFalse(cache.blocks(new NavigationSearchKey(match, 2, key.targetId(), 1, 1, 1, target, 7, key.obstacleRevision()), position));
        assertFalse(cache.blocks(new NavigationSearchKey(match, 1, key.targetId(), 2, 1, 1, target, 7, key.obstacleRevision()), position));
        assertFalse(cache.blocks(new NavigationSearchKey(match, 1, key.targetId(), 1, 1, 1, target, 7, 2), position));
        cache.remember(key, position, new NavigationSearchResult.NoStartingNode());
        assertFalse(cache.unreachable());
        assertTrue(cache.blocks(key, position.add(.1, 0, 0)));
        assertFalse(cache.blocks(key, position.add(1, 0, 0)));
        cache.clear(); assertFalse(cache.blocks(key, position));
    }
    private static final class ManualExecutor implements Executor {
        final Queue<Runnable> tasks = new ArrayDeque<>();
        @Override public void execute(Runnable task) { tasks.add(task); }
        void runNext() { tasks.remove().run(); }
    }
    @Test void supersededAndDisconnectedResultsCannotPublishEvenAfterWorkerCompletion() {
        var worker = new ManualExecutor(); var owner = new ManualExecutor();
        var searches = new NavigationSearchController(worker, owner);
        var published = new ArrayList<NavigationRoute>();
        searches.request(() -> NavigationRoute.EMPTY, published::add, error -> fail(error));
        worker.runNext(); // Old result is queued to the client, but not installed.
        searches.request(() -> NavigationRoute.EMPTY, published::add, error -> fail(error));
        owner.runNext();
        assertTrue(published.isEmpty());
        assertTrue(searches.searching());
        worker.runNext(); searches.cancel(); owner.runNext();
        assertTrue(published.isEmpty());
        assertFalse(searches.searching());
        searches.request(() -> NavigationRoute.EMPTY, published::add, error -> fail(error));
        worker.runNext(); owner.runNext();
        assertEquals(1, published.size());
    }
    @Test void cancelledQueuedTasksDoNoWorkAndRejectedSubmissionSettlesTheRequest() {
        var worker = new ManualExecutor();
        var searches = new NavigationSearchController(worker, Runnable::run);
        searches.request(() -> { fail("Cancelled search executed"); return NavigationRoute.EMPTY; }, route -> fail("Published"), error -> fail(error));
        searches.cancel(); worker.runNext();
        var failures = new ArrayList<Exception>();
        var rejected = new NavigationSearchController(task -> { throw new java.util.concurrent.RejectedExecutionException(); }, Runnable::run);
        rejected.request(() -> NavigationRoute.EMPTY, route -> fail("Published"), failures::add);
        assertFalse(rejected.searching());
        assertEquals(1, failures.size());
    }
    @Test void retirementSettlesWithoutRunningQueuedOwnerPublication() {
        var worker = new ManualExecutor();
        var owner = new ManualExecutor();
        var finished = new java.util.concurrent.atomic.AtomicInteger();
        var searches = new NavigationSearchController(worker, owner);
        searches.request(() -> NavigationRoute.EMPTY, route -> fail("Retired search published"), error -> fail(error), finished::incrementAndGet);
        worker.runNext();
        assertEquals(1, owner.tasks.size());
        assertTrue(searches.retire().isDone());
        assertEquals(1, finished.get());
        assertThrows(IllegalStateException.class,
            () -> searches.request(() -> NavigationRoute.EMPTY, route -> {}, error -> {}));
    }

    @Test void queuedRetirementReleasesTheWorkerOnceEvenIfItsTaskRunsLater() {
        var worker = new ManualExecutor();
        var finished = new java.util.concurrent.atomic.AtomicInteger();
        var searches = new NavigationSearchController(worker, Runnable::run);
        searches.request(() -> { fail("Retired search ran"); return NavigationRoute.EMPTY; }, route -> {}, error -> fail(error), finished::incrementAndGet);
        assertTrue(searches.retire().isDone());
        worker.runNext();
        assertEquals(1, finished.get());
    }

    @Test void cancellationLeavesTheSharedFileReadable(@TempDir Path directory) throws Exception {
        var path = Files.write(directory.resolve("navigation.bin"), new byte[] {42});
        var beforeRead = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        var observed = new AtomicInteger(-1);
        var finished = new AtomicInteger();
        var outcome = new AtomicReference<Throwable>();
        var owner = new ManualExecutor();

        try (var file = FileChannel.open(path); var worker = Executors.newSingleThreadExecutor()) {
            var searches = new NavigationSearchController(worker, owner);
            searches.request(checkpoint -> {
                checkpoint.run();
                beforeRead.countDown();
                boolean interrupted = false;
                while (proceed.getCount() > 0) {
                    try { proceed.await(); }
                    catch (InterruptedException caught) { interrupted = true; }
                }
                if (interrupted) Thread.currentThread().interrupt();
                var bytes = ByteBuffer.allocate(1);
                observed.set(file.read(bytes, 0));
                checkpoint.run();
                return NavigationRoute.EMPTY;
            }, route -> outcome.set(new AssertionError("Cancelled search published")), outcome::set, finished::incrementAndGet);

            try {
                assertTrue(beforeRead.await(5, TimeUnit.SECONDS));
                var retired = searches.retire();
                assertFalse(retired.isDone());
                proceed.countDown();
                retired.get(5, TimeUnit.SECONDS);
            } finally {
                proceed.countDown();
            }
            owner.runNext();
            assertNull(outcome.get());
            assertEquals(1, observed.get());
            assertEquals(1, finished.get());
            assertTrue(file.isOpen());
            assertEquals(1, file.read(ByteBuffer.allocate(1), 0));
        }
    }

    @Test void runningCancellationWaitsForWorkerExitAndQueuedRemovalClosesImmediately() throws Exception {
        var admitted = new java.util.concurrent.CountDownLatch(1);
        var exit = new java.util.concurrent.CountDownLatch(1);
        var finished = new java.util.concurrent.CountDownLatch(1);
        var queuedClosed = new java.util.concurrent.atomic.AtomicInteger();
        var retirement = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CompletableFuture<Void>>();
        var owner = new ManualExecutor();
        try (var worker = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0,
                java.util.concurrent.TimeUnit.MILLISECONDS, new java.util.concurrent.ArrayBlockingQueue<>(1))) {
            var searches = new NavigationSearchController(worker, owner);
            try {
                searches.request(() -> {
                    admitted.countDown();
                    while (exit.getCount() != 0) {
                        try { exit.await(); }
                        catch (InterruptedException ignored) {}
                    }
                    return NavigationRoute.EMPTY;
                }, route -> fail("Cancelled search published"), error -> fail(error), finished::countDown);
                assertTrue(admitted.await(5, java.util.concurrent.TimeUnit.SECONDS));
                searches.cancel();
                assertEquals(1, finished.getCount());

                searches.request(() -> { fail("Removed search ran"); return NavigationRoute.EMPTY; },
                    route -> fail("Removed search published"), error -> fail(error), queuedClosed::incrementAndGet);
                searches.cancel();
                assertEquals(1, queuedClosed.get());
                assertTrue(worker.getQueue().isEmpty());
                retirement.set(searches.retire());
                assertFalse(retirement.get().isDone());
            } finally {
                exit.countDown();
            }
            assertTrue(finished.await(5, java.util.concurrent.TimeUnit.SECONDS));
            retirement.get().get(5, java.util.concurrent.TimeUnit.SECONDS);
            worker.shutdown();
        }
        owner.runNext();
    }
}

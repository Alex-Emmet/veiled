package net.methanium.veiled.infrastructure.acoustic.search;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;
import static org.junit.jupiter.api.Assertions.*;

class AcousticFieldSchedulerTest {
    @Test void coalescesSourcesAndRejectsCompletionsAfterInvalidationOrShutdown() {
        var worker = new ArrayDeque<Runnable>();
        var results = new ArrayList<AcousticFieldResult>();
        var scheduler = new AcousticFieldScheduler(worker::add, results::add, failure -> fail(failure));
        var grid = AcousticTestGrid.line(4, AcousticCellType.AIR);
        var topology = AcousticTestGrid.topology(grid);
        var portals = new PortalStateTracker(List.of(), ignored -> PortalRuntimeState.invalid());
        var chunks = Set.of(net.minecraft.world.level.ChunkPos.pack(grid.minX() >> 4, grid.minZ() >> 4));
        var profile = net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER;
        var traversal = new IndexedAcousticTraversal(topology, portals, chunks);
        var key = new AcousticFieldKey(BlockPos.ZERO, AcousticMedium.AIR, AcousticMode.DAY, profile, 1, 0);
        var request = new AcousticFieldRequest(key, traversal);
        scheduler.request(request); scheduler.request(request);
        assertEquals(1, worker.size()); assertEquals(1, scheduler.pendingCount());
        worker.removeFirst().run();
        scheduler.cancelPending();
        var reloaded = new AcousticFieldKey(BlockPos.ZERO, AcousticMedium.AIR, AcousticMode.DAY, profile, 3, 0);
        scheduler.request(new AcousticFieldRequest(reloaded, traversal));
        var finished = scheduler.workersFinished();
        assertFalse(finished.isDone());
        worker.removeFirst().run();
        assertTrue(finished.isDone());
        assertEquals(1, scheduler.pendingCount());
        assertTrue(scheduler.completionBytes() > 0);
        assertTrue(results.isEmpty());

        scheduler.drainCompleted();
        scheduler.drainCompleted();
        assertEquals(0, scheduler.pendingCount());
        assertEquals(0, scheduler.completionBytes());
        assertEquals(1, results.size());
        assertEquals(reloaded, results.getFirst().key());
        var reference = new IndexedAcousticPathfinder().search(traversal, BlockPos.ZERO, AcousticMedium.AIR,
            AcousticMode.DAY, profile);
        for (int i = 0; i < grid.cellCount(); i++) {
            var pos = new BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i));
            assertEquals(reference.costAt(pos), results.getFirst().field().costAt(pos));
        }
        scheduler.request(request); worker.removeFirst().run(); scheduler.release(); scheduler.drainCompleted();
        scheduler.request(request); assertTrue(worker.isEmpty()); assertEquals(1, results.size());
    }
    @Test void rejectionDoesNotRunSearchOnOwnerOrLeavePendingWork() {
        var failures = new ArrayList<Throwable>();
        var scheduler = new AcousticFieldScheduler(task -> { throw new RejectedExecutionException(); },
            ignored -> fail("Rejected task completed"), failures::add);
        scheduler.request(new AcousticFieldRequest(new AcousticFieldKey(BlockPos.ZERO, AcousticMedium.AIR, AcousticMode.DAY, 0, 0), null));
        assertEquals(0, scheduler.pendingCount()); assertEquals(1, failures.size());
    }

    @Test void queuedCancellationSettlesWithoutStartingTheSearch() {
        var worker = new ArrayDeque<Runnable>();
        var scheduler = new AcousticFieldScheduler(worker::add, ignored -> fail("Cancelled work published"),
            failure -> fail(failure), ignored -> fail("Cancelled work started"));
        scheduler.request(new AcousticFieldRequest(new AcousticFieldKey(BlockPos.ZERO, AcousticMedium.AIR, AcousticMode.DAY, 0, 0), null));
        var finished = scheduler.workersFinished();

        scheduler.cancelPending();
        assertTrue(finished.isDone());
        worker.removeFirst().run();
        scheduler.drainCompleted();
        assertEquals(0, scheduler.pendingCount());
    }

    @Test void runningCancellationKeepsInputsUntilSearchReturns() throws InterruptedException {
        var worker = new ArrayDeque<Runnable>();
        var entered = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var exit = new CountDownLatch(1);
        var scheduler = new AcousticFieldScheduler(worker::add, ignored -> fail("Retired work published"),
            failure -> fail(failure), ignored -> {
                entered.countDown();
                while (true) {
                    try {
                        exit.await();
                        throw new IllegalStateException("The retired worker returned late");
                    } catch (InterruptedException cancelled) {
                        interrupted.countDown();
                    }
                }
            });
        scheduler.request(new AcousticFieldRequest(new AcousticFieldKey(BlockPos.ZERO, AcousticMedium.AIR, AcousticMode.DAY, 0, 0), null));
        var thread = Thread.startVirtualThread(worker.removeFirst());

        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var finished = scheduler.workersFinished();
            scheduler.release();
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
            assertFalse(finished.isDone());
            assertFalse(scheduler.workersFinished().isDone());
            assertEquals(0, scheduler.pendingCount());
            exit.countDown();
            finished.orTimeout(5, TimeUnit.SECONDS).join();
            scheduler.drainCompleted();
            assertEquals(0, scheduler.completionBytes());
        } finally {
            exit.countDown();
            thread.join();
        }
    }
}

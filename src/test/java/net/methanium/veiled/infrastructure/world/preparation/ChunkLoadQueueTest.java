package net.methanium.veiled.infrastructure.world.preparation;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChunkLoadQueueTest {
    @Test void stagedBarriersAdvanceBeforeBackgroundAndIgnoreDuplicateCompletions() {
        var tracker = new ChunkReadinessTracker(new MatchChunkPlan(Set.of(1L), Set.of(2L), Set.of(3L, 4L)));
        tracker.completed(2);
        assertFalse(tracker.readiness().phaseReady().isDone());
        tracker.completed(1);
        assertTrue(tracker.readiness().initialReady().isDone());
        assertTrue(tracker.readiness().phaseReady().isDone());
        tracker.completed(3); tracker.completed(3);
        assertFalse(tracker.readiness().allReady().isDone());
        tracker.completed(4); assertTrue(tracker.readiness().allReady().isDone());
        var empty = new ChunkReadinessTracker(new MatchChunkPlan(Set.of(), Set.of(), Set.of()));
        assertTrue(empty.readiness().allReady().isDone());
    }
    @Test void requiredFailureFailsOutstandingBarriersButBackgroundFailurePreservesReadyBarriers() {
        var tracker = new ChunkReadinessTracker(new MatchChunkPlan(Set.of(1L), Set.of(2L), Set.of(3L)));
        tracker.completed(1); tracker.fail(new IllegalStateException("phase failed"));
        assertFalse(tracker.readiness().initialReady().isCompletedExceptionally());
        assertTrue(tracker.readiness().phaseReady().isCompletedExceptionally());
        assertTrue(tracker.readiness().allReady().isCompletedExceptionally());
    }
    @Test void requestsAreBoundedOrderedAndLateCompletionsCannotRestartCancellation() {
        var callbacks = new ArrayDeque<Runnable>();
        var issued = new ArrayList<Long>();
        var loads = new HashMap<Long, CompletableFuture<Void>>();
        var completed = new java.util.concurrent.atomic.AtomicInteger();
        var queue = new ChunkLoadQueue(List.of(3L, 1L, 2L, 4L), 2, callbacks::add, issued::add, packed -> {
            var load = new CompletableFuture<Void>(); loads.put(packed, load); return load;
        }, completed::incrementAndGet);
        queue.pump();
        assertEquals(List.of(3L, 1L), issued);
        loads.get(3L).complete(null);
        assertEquals(2, issued.size());
        callbacks.removeFirst().run();
        assertEquals(List.of(3L, 1L, 2L), issued);
        assertEquals(1, completed.get());
        queue.cancel();
        loads.get(1L).complete(null); loads.get(2L).complete(null);
        while (!callbacks.isEmpty()) callbacks.removeFirst().run();
        assertEquals(3, issued.size());
        assertTrue(queue.future().isCancelled());
    }

    @Test void failureStopsIssuingAndImmediateCompletionsStillWaitForOwnerThread() {
        var callbacks = new ArrayDeque<Runnable>();
        var issued = new ArrayList<Long>();
        var queue = new ChunkLoadQueue(List.of(1L, 2L, 3L), 1, callbacks::add, issued::add,
            packed -> CompletableFuture.failedFuture(new IllegalStateException("failed")), () -> fail("Failed load counted"));
        queue.pump();
        assertFalse(queue.future().isDone());
        callbacks.removeFirst().run();
        assertTrue(queue.future().isCompletedExceptionally());
        assertEquals(List.of(1L), issued);
        var cancelled = new ChunkLoadQueue(List.of(1L), 1, callbacks::add,
            packed -> fail("Acquired after cancellation"), packed -> fail("Requested after cancellation"), () -> {});
        cancelled.cancel(); cancelled.pump();
    }
}

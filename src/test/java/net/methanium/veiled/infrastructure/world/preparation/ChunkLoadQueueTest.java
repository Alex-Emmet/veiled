package net.methanium.veiled.infrastructure.world.preparation;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChunkLoadQueueTest {
    private static ChunkLoadQueue.Source source(ArrayDeque<Long> pending) {
        return new ChunkLoadQueue.Source() {
            @Override public Long poll() { return pending.pollFirst(); }
            @Override public boolean exhausted() { return pending.isEmpty(); }
            @Override public void cancel() { pending.clear(); }
        };
    }

    private static ChunkReadinessTracker tracker(MatchChunkPlan plan) {
        var tracker = new ChunkReadinessTracker();
        var identity = new ChunkPlanIdentity("fixture", 0);
        try (var reader = plan.reader(identity)) {
            ChunkPlanPage page;
            do {
                page = reader.next(16, 16, new net.methanium.veiled.infrastructure.world.storage.IoCancellation());
                tracker.admitted(page);
            } while (page.availability() != PlanAvailability.EXHAUSTED);
        } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
        return tracker;
    }

    private static ChunkLoadQueue queue(Collection<Long> chunks, int capacity,
            java.util.function.Consumer<Runnable> schedule, java.util.function.LongConsumer acquire,
            java.util.function.LongFunction<CompletableFuture<?>> request, Runnable completed) {
        var pending = new ArrayDeque<>(new LinkedHashSet<>(chunks));
        return new ChunkLoadQueue(source(pending), capacity, new ChunkLoadQueue.TickBudget(64, 64, 100, () -> 0), schedule,
            acquire, request, completed, ignored -> {}, ignored -> {});
    }

    @Test void stagedBarriersAdvanceBeforeBackgroundAndIgnoreDuplicateCompletions() {
        var tracker = tracker(new MatchChunkPlan(Set.of(1L), Set.of(2L), Set.of(3L, 4L)));
        tracker.completed(2);
        assertFalse(tracker.readiness().phaseReady().isDone());
        tracker.completed(1);
        assertTrue(tracker.readiness().initialReady().isDone());
        assertTrue(tracker.readiness().phaseReady().isDone());
        tracker.completed(3); tracker.completed(3);
        assertFalse(tracker.readiness().allReady().isDone());
        tracker.completed(4); assertTrue(tracker.readiness().allReady().isDone());
        var empty = tracker(new MatchChunkPlan(Set.of(), Set.of(), Set.of()));
        assertTrue(empty.readiness().allReady().isDone());
    }
    @Test void requiredFailureFailsOutstandingBarriersButBackgroundFailurePreservesReadyBarriers() {
        var tracker = tracker(new MatchChunkPlan(Set.of(1L), Set.of(2L), Set.of(3L)));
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
        var queue = queue(List.of(3L, 1L, 2L, 4L), 2, callbacks::add, issued::add, packed -> {
            var load = new CompletableFuture<Void>(); loads.put(packed, load); return load;
        }, completed::incrementAndGet);
        queue.tick(0);
        assertEquals(List.of(3L, 1L), issued);
        loads.get(3L).complete(null);
        assertEquals(2, issued.size());
        callbacks.removeFirst().run();
        queue.tick(1);
        assertEquals(List.of(3L, 1L, 2L), issued);
        assertEquals(1, completed.get());
        queue.cancel();
        loads.get(1L).complete(null); loads.get(2L).complete(null);
        while (!callbacks.isEmpty()) callbacks.removeFirst().run();
        queue.tick(2);
        assertEquals(3, issued.size());
        assertTrue(queue.future().isCancelled());
    }

    @Test void failureStopsIssuingAndImmediateCompletionsStillWaitForOwnerThread() {
        var callbacks = new ArrayDeque<Runnable>();
        var issued = new ArrayList<Long>();
        var queue = queue(List.of(1L, 2L, 3L), 1, callbacks::add, issued::add,
            packed -> CompletableFuture.failedFuture(new IllegalStateException("failed")), () -> fail("Failed load counted"));
        queue.tick(0);
        assertFalse(queue.future().isDone());
        callbacks.removeFirst().run();
        queue.tick(1);
        assertTrue(queue.future().isCompletedExceptionally());
        assertEquals(List.of(1L), issued);
        var cancelled = queue(List.of(1L), 1, callbacks::add,
            packed -> fail("Acquired after cancellation"), packed -> fail("Requested after cancellation"), () -> {});
        cancelled.cancel(); cancelled.tick(0);
    }

    @Test void immediateCompletionsCannotReplenishSubmissionAllowanceWithinOneTick() {
        var pending = new ArrayDeque<>(List.of(1L, 2L, 3L, 4L, 5L));
        var issued = new ArrayList<Long>();
        var budget = new ChunkLoadQueue.TickBudget(2, 8, 100, () -> 0);
        var queue = new ChunkLoadQueue(source(pending), 8, budget,
            Runnable::run, issued::add, ignored -> CompletableFuture.completedFuture(null), () -> {},
            ignored -> {}, ignored -> {});
        var other = new ChunkLoadQueue(source(new ArrayDeque<>(List.of(6L))), 8, budget,
            Runnable::run, issued::add, ignored -> CompletableFuture.completedFuture(null), () -> {},
            ignored -> {}, ignored -> {});
        for (int i = 0; i < 100; i++) {
            queue.tick(42);
            other.tick(42);
        }
        assertEquals(List.of(1L, 2L), issued);
        other.tick(43);
        queue.tick(43);
        queue.tick(43);
        assertEquals(List.of(1L, 2L, 6L, 3L), issued);
        queue.tick(44);
        queue.tick(44);
        assertTrue(queue.future().isDone());
    }

    @Test void elapsedTimeAndCompletionAllowancesAreNotResetByRepeatedTicks() {
        var pending = new ArrayDeque<>(List.of(1L, 2L, 3L));
        long[] clock = {0};
        int[] completed = {0};
        var queue = new ChunkLoadQueue(source(pending), 8, new ChunkLoadQueue.TickBudget(8, 1, 10, () -> clock[0]), Runnable::run,
            ignored -> clock[0] += 10, ignored -> CompletableFuture.completedFuture(null),
            () -> completed[0]++, ignored -> {}, ignored -> {});
        queue.tick(1);
        queue.tick(1);
        assertEquals(0, completed[0]);
        assertEquals(2, pending.size());
        queue.tick(2);
        queue.tick(2);
        assertEquals(1, completed[0]);
        assertEquals(1, pending.size());
    }

    @Test void unknownTotalsDoNotBecomeReadyUntilProductionIsSealed() {
        var tracker = new ChunkReadinessTracker();
        var identity = new ChunkPlanIdentity("runtime", 1);
        tracker.admitted(new ChunkPlanPage(identity, 0, PlanAvailability.PAGE,
            List.of(new PlannedChunk(1, ChunkPriority.INITIAL)), 1, Set.of()));
        tracker.completed(1);
        assertFalse(tracker.readiness().initialReady().isDone());
        tracker.admitted(new ChunkPlanPage(identity, 1, PlanAvailability.PAGE, List.of(), 8,
            Set.of(ChunkPriority.INITIAL)));
        assertTrue(tracker.readiness().initialReady().isDone());
        assertFalse(tracker.readiness().phaseReady().isDone());
        tracker.admitted(new ChunkPlanPage(identity, 2, PlanAvailability.EXHAUSTED, List.of(), 0,
            EnumSet.allOf(ChunkPriority.class)));
        assertTrue(tracker.readiness().allReady().isDone());
    }

    @Test void duplicateAdapterCallbacksCannotCountOrRetireARequestTwice() {
        var pending = new ArrayDeque<>(List.of(1L));
        var callbacks = new ArrayList<java.util.function.BiConsumer<? super Void, ? super Throwable>>();
        var request = new CompletableFuture<Void>() {
            @Override public CompletableFuture<Void> whenComplete(
                    java.util.function.BiConsumer<? super Void, ? super Throwable> callback) {
                callbacks.add(callback);
                return this;
            }
        };
        int[] completed = {0};
        var queue = new ChunkLoadQueue(source(pending), 1, new ChunkLoadQueue.TickBudget(2, 2, 100, () -> 0), Runnable::run,
            ignored -> {}, ignored -> request, () -> completed[0]++, ignored -> {}, ignored -> {});
        queue.tick(1);
        callbacks.getFirst().accept(null, null);
        callbacks.getFirst().accept(null, null);
        queue.tick(1);
        assertEquals(1, completed[0]);
        assertTrue(queue.future().isDone());
        assertTrue(queue.settled());
    }
}

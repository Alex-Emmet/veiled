package net.methanium.veiled.infrastructure.world.preparation;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.LongFunction;
import java.util.function.LongConsumer;

/** All state belongs to the owner thread, including callbacks from already completed requests. */
final class ChunkLoadQueue {
    private final ArrayDeque<Long> pending;
    private final int capacity;
    private final Consumer<Runnable> schedule;
    private final LongConsumer acquire;
    private final LongFunction<CompletableFuture<?>> request;
    private final Runnable completed;
    private final LongConsumer onChunkReady;
    private final IntConsumer outstandingChanged;
    private final CompletableFuture<Void> future = new CompletableFuture<>();
    private int inFlight;

    ChunkLoadQueue(Collection<Long> chunks, int capacity, Consumer<Runnable> schedule,
            LongConsumer acquire, LongFunction<CompletableFuture<?>> request, Runnable completed) {
        this(chunks, capacity, schedule, acquire, request, completed, ignored -> {});
    }
    ChunkLoadQueue(Collection<Long> chunks, int capacity, Consumer<Runnable> schedule,
            LongConsumer acquire, LongFunction<CompletableFuture<?>> request, Runnable completed, LongConsumer onChunkReady) {
        this(chunks, capacity, schedule, acquire, request, completed, onChunkReady, ignored -> {});
    }

    ChunkLoadQueue(Collection<Long> chunks, int capacity, Consumer<Runnable> schedule,
            LongConsumer acquire, LongFunction<CompletableFuture<?>> request, Runnable completed,
            LongConsumer onChunkReady, IntConsumer outstandingChanged) {
        if (capacity <= 0) throw new IllegalArgumentException("Outstanding chunk limit must be positive");
        pending = new ArrayDeque<>(new java.util.LinkedHashSet<>(chunks));
        this.capacity = capacity; this.schedule = schedule; this.acquire = acquire;
        this.request = request; this.completed = completed;
        this.onChunkReady = onChunkReady;
        this.outstandingChanged = outstandingChanged;
    }
    CompletableFuture<Void> future() { return future; }
    void cancel() { future.cancel(false); pending.clear(); }
    void pump() {
        try (var scope = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.CHUNK_PREPARE)) {
            if (future.isDone()) return;
            while (inFlight < capacity && !pending.isEmpty()) {
                long packed = pending.removeFirst();
                try {
                    acquire.accept(packed);
                    outstandingChanged.accept(++inFlight);
                    request.apply(packed).whenComplete((ignored, failure) -> schedule.accept(() -> {
                        inFlight--;
                        if (future.isDone()) return;
                        outstandingChanged.accept(inFlight);
                        if (failure != null) { future.completeExceptionally(failure); pending.clear(); return; }
                        completed.run();
                        onChunkReady.accept(packed);
                        pump();
                    }));
                } catch (RuntimeException failure) {
                    future.completeExceptionally(failure);
                    pending.clear();
                    return;
                }
            }
            if (pending.isEmpty() && inFlight == 0) future.complete(null);
        }
    }
}

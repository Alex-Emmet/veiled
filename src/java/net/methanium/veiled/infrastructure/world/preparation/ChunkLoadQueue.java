package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.infrastructure.world.WorldWorkBudget;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;

/** Requests and settlement messages are owned by the server thread. */
final class ChunkLoadQueue {
    interface Source {
        Long poll();
        boolean exhausted();
        default void tick() {}
        default void cancel() {}
        default boolean settled() { return true; }
        default long examinedCandidates() { return 0; }
    }

    static final class TickBudget {
        private final int submissions, completions;
        private final long nanos;
        private final LongSupplier clock;
        private long tick = Long.MIN_VALUE, started;
        private int issued, processed;

        TickBudget(int submissions, int completions, long nanos, LongSupplier clock) {
            if (submissions < 1 || completions < 1 || nanos < 1)
                throw new IllegalArgumentException("Chunk scheduler allowances must be positive");
            this.submissions = submissions;
            this.completions = completions;
            this.nanos = nanos;
            this.clock = clock;
        }

        boolean start(long serverTick) {
            if (tick == serverTick) return false;
            tick = serverTick;
            started = clock.getAsLong();
            issued = processed = 0;
            return true;
        }

        boolean withinTime() { return clock.getAsLong() - started < nanos; }
    }

    private final Source source;
    private final int capacity;
    private final TickBudget budget;
    private final Consumer<Runnable> schedule;
    private final LongConsumer acquire, onChunkReady;
    private final LongFunction<CompletableFuture<?>> request;
    private final Runnable completed;
    private final IntConsumer outstandingChanged;
    private final CompletableFuture<Void> future = new CompletableFuture<>();
    private final CompletableFuture<Void> settlement = new CompletableFuture<>();
    private final Set<Object> tokens = new HashSet<>();
    private final ArrayDeque<Runnable> messages = new ArrayDeque<>();
    private boolean pumping;

    ChunkLoadQueue(Source source, int capacity, TickBudget budget,
            Consumer<Runnable> schedule, LongConsumer acquire, LongFunction<CompletableFuture<?>> request,
            Runnable completed, LongConsumer onChunkReady, IntConsumer outstandingChanged) {
        if (capacity < 1) throw new IllegalArgumentException("Chunk capacity must be positive");
        this.source = source;
        this.capacity = capacity;
        this.budget = budget;
        this.schedule = schedule;
        this.acquire = acquire;
        this.request = request;
        this.completed = completed;
        this.onChunkReady = onChunkReady;
        this.outstandingChanged = outstandingChanged;
    }

    CompletableFuture<Void> future() { return future; }
    CompletableFuture<Void> settlement() { return settlement.copy(); }
    int outstanding() { return tokens.size(); }

    boolean settled() {
        boolean done = tokens.isEmpty() && messages.isEmpty() && source.settled();
        if (future.isDone() && done) settlement.complete(null);
        return done;
    }

    void cancel() {
        source.cancel();
        future.cancel(false);
    }

    void tick(long serverTick) {
        tick(serverTick, null);
    }

    void tick(long serverTick, WorldWorkBudget worldBudget) {
        budget.start(serverTick);
        if (pumping) return;
        pumping = true;
        try {
            while (!messages.isEmpty() && budget.processed < budget.completions && withinTime(worldBudget)) {
                budget.processed++;
                messages.removeFirst().run();
            }
            if (!withinTime(worldBudget)) return;
            source.tick();
            if (future.isDone()) return;
            while (tokens.size() < capacity && budget.issued < budget.submissions && withinTime(worldBudget)) {
                Long packed = source.poll();
                if (packed == null) break;
                budget.issued++;
                Object token = new Object();
                tokens.add(token);
                try {
                    acquire.accept(packed);
                    outstandingChanged.accept(tokens.size());
                    request.apply(packed).whenComplete((ignored, failure) -> schedule.accept(() -> {
                        messages.addLast(() -> settle(token, packed, failure));
                    }));
                } catch (RuntimeException failure) {
                    settle(token, packed, failure);
                }
                if (future.isDone()) break;
            }
            if (source.exhausted() && tokens.isEmpty() && !future.isDone()) future.complete(null);
        } catch (RuntimeException failure) {
            fail(failure);
        } finally {
            pumping = false;
        }
    }

    private boolean withinTime(WorldWorkBudget worldBudget) {
        return budget.withinTime() && (worldBudget == null || worldBudget.withinTime());
    }

    private void settle(Object token, long packed, Throwable failure) {
        if (!tokens.remove(token)) return;
        outstandingChanged.accept(tokens.size());
        if (future.isDone()) return;
        if (failure != null) { fail(failure); return; }
        completed.run();
        onChunkReady.accept(packed);
    }

    private void fail(Throwable failure) {
        source.cancel();
        future.completeExceptionally(failure);
    }
}

package net.methanium.veiled.infrastructure.world.preparation;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.*;

/** Readiness requires sealed production and successful settlement of every admitted request. */
final class ChunkReadinessTracker {
    private final Map<Long, ChunkPriority> pending = new HashMap<>();
    private final long[] produced = new long[ChunkPriority.values().length];
    private final long[] completed = new long[ChunkPriority.values().length];
    private final EnumSet<ChunkPriority> sealed = EnumSet.noneOf(ChunkPriority.class);
    private final MatchChunkReadiness readiness = new MatchChunkReadiness(
        new CompletableFuture<>(), new CompletableFuture<>(), new CompletableFuture<>());

    ChunkReadinessTracker() {}

    MatchChunkReadiness readiness() { return readiness; }

    void admitted(ChunkPlanPage page) {
        for (var entry : page.entries()) {
            if (pending.putIfAbsent(entry.packed(), entry.priority()) != null)
                throw new IllegalStateException("Duplicate admitted chunk");
            int index = entry.priority().ordinal();
            produced[index] = Math.incrementExact(produced[index]);
        }
        sealed.addAll(page.sealedPriorities());
        advance();
    }

    void completed(long key) {
        var priority = pending.remove(key);
        if (priority == null) return;
        int index = priority.ordinal();
        completed[index] = Math.incrementExact(completed[index]);
        advance();
    }

    private boolean ready(ChunkPriority priority) {
        return sealed.contains(priority) && produced[priority.ordinal()] == completed[priority.ordinal()];
    }

    private void advance() {
        if (!ready(ChunkPriority.INITIAL)) return;
        if (readiness.initialReady().complete(null)) PerformanceRegistry.shared.add(PerformanceCounter.CHUNK_INITIAL_READY, 1);
        if (!ready(ChunkPriority.PHASE)) return;
        if (readiness.phaseReady().complete(null)) PerformanceRegistry.shared.add(PerformanceCounter.CHUNK_PHASE_READY, 1);
        if (ready(ChunkPriority.BACKGROUND) && readiness.allReady().complete(null))
            PerformanceRegistry.shared.add(PerformanceCounter.CHUNK_BACKGROUND_READY, 1);
    }

    void fail(Throwable failure) {
        readiness.initialReady().completeExceptionally(failure);
        readiness.phaseReady().completeExceptionally(failure);
        readiness.allReady().completeExceptionally(failure);
    }
}

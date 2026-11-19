package net.methanium.veiled.infrastructure.world.preparation;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.*;

/** Owner-thread barriers. Removing keys makes duplicate callbacks harmless. */
final class ChunkReadinessTracker {
    private final Set<Long> initial, phase, background;
    private final MatchChunkReadiness readiness = new MatchChunkReadiness(
        new CompletableFuture<>(), new CompletableFuture<>(), new CompletableFuture<>());
    ChunkReadinessTracker(MatchChunkPlan plan) {
        initial = new HashSet<>(plan.initialPositions()); phase = new HashSet<>(plan.phasePositions());
        phase.removeAll(initial);
        background = new HashSet<>(plan.background()); background.removeAll(initial); background.removeAll(phase);
        advance();
    }
    MatchChunkReadiness readiness() { return readiness; }
    void completed(long key) { initial.remove(key); phase.remove(key); background.remove(key); advance(); }
    private void advance() {
        if (!initial.isEmpty()) return;
        if (readiness.initialReady().complete(null)) PerformanceRegistry.shared.add(PerformanceCounter.CHUNK_INITIAL_READY, 1);
        if (!phase.isEmpty()) return;
        if (readiness.phaseReady().complete(null)) PerformanceRegistry.shared.add(PerformanceCounter.CHUNK_PHASE_READY, 1);
        if (background.isEmpty() && readiness.allReady().complete(null)) PerformanceRegistry.shared.add(PerformanceCounter.CHUNK_BACKGROUND_READY, 1);
    }
    void fail(Throwable failure) {
        readiness.initialReady().completeExceptionally(failure);
        readiness.phaseReady().completeExceptionally(failure);
        readiness.allReady().completeExceptionally(failure);
    }
}

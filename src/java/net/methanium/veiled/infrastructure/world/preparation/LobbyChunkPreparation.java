package net.methanium.veiled.infrastructure.world.preparation;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;

final class LobbyChunkPreparation implements AutoCloseable {
    private final LobbyChunkPlan plan;
    private final Supplier<ChunkPreparationHandle> prepareBackground;
    private final CompletableFuture<Void> requiredReady;
    private final CompletableFuture<Void> requiredSettlement;
    private ChunkPreparationHandle required;

    LobbyChunkPreparation(LobbyChunkPlan plan, ChunkPreparationHandle required,
            Supplier<ChunkPreparationHandle> prepareBackground, long requiredStarted) {
        this.plan = plan;
        this.required = required;
        this.prepareBackground = prepareBackground;
        this.requiredSettlement = required.settlement();
        requiredReady = required.future().thenAccept(ignored -> PerformanceRegistry.shared.recordWall(
            PerformanceStage.LOBBY_REQUIRED_CHUNKS, System.nanoTime() - requiredStarted));
    }

    java.util.Iterator<Long> requiredMembership() { return plan.beforeAdmission().iterator(); }

    long completedRequiredChunks() { return required.completedChunks(); }

    CompletableFuture<Void> settlement() { return requiredSettlement.copy(); }

    CompletableFuture<Void> requiredReady() { return requiredReady.copy(); }

    Active transferToRuntime() {
        if (required == null) throw new IllegalStateException("Lobby chunks no longer belong to preparation");

        var residency = required.future().join();
        var active = new Active(residency, prepareBackground);
        residency.retainOnly(plan.residency());
        required = null;
        return active;
    }

    @Override public void close() {
        if (required == null) return;

        required.cancel();
        required = null;
    }

    static final class Active implements AutoCloseable {
        private final PreparedChunkLease residency;
        private final CompletableFuture<Void> backgroundSettled = new CompletableFuture<>();
        private Supplier<ChunkPreparationHandle> startBackground;
        private ChunkPreparationHandle background;
        private long backgroundStarted;

        private Active(PreparedChunkLease residency, Supplier<ChunkPreparationHandle> startBackground) {
            this.residency = residency;
            this.startBackground = startBackground;
        }

        CompletableFuture<Void> backgroundSettled() { return backgroundSettled.copy(); }

        CompletableFuture<Void> releaseCompletion() {
            return CompletableFuture.allOf(residency.releaseCompletion(), background == null
                ? CompletableFuture.completedFuture(null) : background.releaseCompletion());
        }

        CompletableFuture<Void> settlement() {
            return CompletableFuture.allOf(residency.releaseCompletion(), background == null
                ? CompletableFuture.completedFuture(null) : background.settlement());
        }

        void tick(String runtimeId) {
            if (backgroundSettled.isDone()) return;

            try {
                if (startBackground != null) {
                    backgroundStarted = System.nanoTime();
                    var start = startBackground;
                    startBackground = null;
                    background = start.get();
                }
                if (!background.future().isDone()) return;

                var tickets = background.future().join();
                tickets.release();
                if (!background.settlement().isDone()) return;
                background.settlement().join();
                background = null;
                backgroundSettled.complete(null);
            } catch (RuntimeException failure) {
                if (background != null) {
                    try {
                        background.cancel();
                    } catch (RuntimeException cleanup) {
                        failure.addSuppressed(cleanup);
                    }
                }
                backgroundSettled.completeExceptionally(failure);
                PerformanceRegistry.shared.add(PerformanceCounter.CHUNK_BACKGROUND_FAILURES, 1);
                Veiled.LOGGER.warn("Background chunk preparation failed for {}", runtimeId, failure);
            }

            PerformanceRegistry.shared.recordWall(PerformanceStage.LOBBY_BACKGROUND_CHUNKS,
                System.nanoTime() - backgroundStarted);
        }

        void cancelBackground() {
            startBackground = null;
            backgroundSettled.completeExceptionally(new CancellationException("Lobby runtime released"));
            if (background != null) {
                background.cancel();
            }
        }

        @Override public void close() {
            try {
                cancelBackground();
            } finally {
                residency.release();
            }
        }
    }
}

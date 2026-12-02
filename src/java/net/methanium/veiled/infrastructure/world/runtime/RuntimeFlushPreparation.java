package net.methanium.veiled.infrastructure.world.runtime;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.minecraft.server.level.ServerLevel;

final class RuntimeFlushPreparation {
    enum Purpose { SOURCE_SNAPSHOT, RETIREMENT }

    private final ServerLevel level;
    private final Purpose purpose;
    private final boolean noSave;
    private final long contentRevision;
    private final long started = System.nanoTime();
    private final FrozenChunkRetirement storage;
    private final FrozenChunkRetirement.Entities entities;
    private final FrozenChunkRetirement.ChunkSaves chunks;
    private final Runnable finalFlush;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private boolean drained;
    private Throwable interruption;
    private CompletableFuture<Void> pendingWrites;
    private boolean released;

    RuntimeFlushPreparation(ServerLevel level, Purpose purpose, Runnable finalFlush) {
        this.level = level;
        this.purpose = purpose;
        this.finalFlush = finalFlush;

        storage = (FrozenChunkRetirement) level.getChunkSource().chunkMap;
        entities = ((FrozenChunkRetirement.EntityOwner) level).veiled$entityStorage();
        chunks = storage.veiled$prepareChunkSaves();
        noSave = level.noSave;
        contentRevision = EditorWorldMutationTracker.contentRevision(level);
        EditorWorldMutationTracker.protect(level);
        level.noSave = false;
    }

    ServerLevel level() { return level; }
    CompletableFuture<Void> ready() { return ready.copy(); }
    boolean isReady() { return ready.state() == java.util.concurrent.Future.State.SUCCESS; }
    boolean isPreparing() { return !ready.isDone(); }

    void advance(WorldWorkBudget budget) {
        if (!isPreparing()) return;
        if (interruption != null) {
            finishInterrupted();
            return;
        }

        try {
            requireCurrent();
            if (!drained) {
                try (var ignored = PerformanceTimer.start(purpose == Purpose.SOURCE_SNAPSHOT
                        ? PerformanceStage.RUNTIME_SNAPSHOT_FLUSH : PerformanceStage.RUNTIME_RELEASE)) {
                    entities.veiled$advanceLoads(budget);
                    drained = chunks.advance(budget);
                }
            }
            if (!drained || !budget.tryAction()) return;

            requireCurrent();
            finalFlush.run();
            if (purpose == Purpose.SOURCE_SNAPSHOT) {
                level.noSave = true;
                PerformanceRegistry.shared.recordWall(PerformanceStage.TEMPLATE_FLUSH, System.nanoTime() - started);
            }
            ready.complete(null);
        } catch (RuntimeException | Error failure) {
            interrupt(failure);
            if (failure instanceof Error error) throw error;
        }
    }

    void cancel() {
        if (!isPreparing() || interruption != null) return;
        interrupt(new CancellationException("Runtime flush cancelled"));
    }

    private void interrupt(Throwable failure) {
        interruption = failure;
        pendingWrites = storage.veiled$chunkWritesSettled();
        finishInterrupted();
    }

    private void finishInterrupted() {
        if (!pendingWrites.isDone()) return;
        if (pendingWrites.state() == java.util.concurrent.Future.State.FAILED)
            interruption.addSuppressed(pendingWrites.exceptionNow());
        release();
        ready.completeExceptionally(interruption);
    }

    void release() {
        if (released) return;
        level.noSave = noSave;
        EditorWorldMutationTracker.unprotect(level);
        released = true;
    }

    private void requireCurrent() {
        if (level.getServer().getLevel(level.dimension()) != level || EditorWorldMutationTracker.contentRevision(level) != contentRevision) {
            throw new IllegalStateException("Runtime changed while preparing storage flush: " + level.dimension().identifier());
        }
    }
}

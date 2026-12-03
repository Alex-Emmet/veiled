package net.methanium.veiled.infrastructure.world.runtime;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.minecraft.server.level.ServerLevel;

final class RuntimeFlushPreparation {
    enum Purpose { SOURCE_SNAPSHOT, RETIREMENT }
    enum Stage { SCANNING_HOLDERS, WAITING_FOR_CHUNK_WRITES, FINAL_FLUSH, READY, RELEASING, RELEASED, BLOCKED }

    private static final class ContentChanged extends IllegalStateException {
        private ContentChanged(ServerLevel level) {
            super("Runtime changed while preparing storage flush: " + level.dimension().identifier());
        }
    }

    private final ServerLevel level;
    private final Purpose purpose;
    private final boolean noSave;
    private final long contentRevision;
    private final long started = System.nanoTime();
    private final FrozenChunkRetirement storage;
    private final FrozenChunkRetirement.Entities entities;
    private final FrozenChunkRetirement.ChunkSaves chunks;
    private final Runnable finalFlush;
    private final IoCancellation cancellation;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private CompletableFuture<Void> scheduledWrites;
    private Throwable interruption;
    private CompletableFuture<Void> pendingWrites;
    private boolean released;
    private boolean retryable;

    RuntimeFlushPreparation(ServerLevel level, Purpose purpose, Runnable finalFlush) {
        this(level, purpose, finalFlush, new IoCancellation());
    }

    RuntimeFlushPreparation(ServerLevel level, Purpose purpose, Runnable finalFlush, IoCancellation cancellation) {
        this.level = level;
        this.purpose = purpose;
        this.finalFlush = finalFlush;
        this.cancellation = cancellation;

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
    boolean canRetry() { return retryable; }

    Stage stage() {
        if (released) return Stage.RELEASED;
        if (ready.isCompletedExceptionally()) return Stage.BLOCKED;
        if (interruption != null) return Stage.RELEASING;
        if (isReady()) return Stage.READY;
        if (scheduledWrites == null) return Stage.SCANNING_HOLDERS;
        return scheduledWrites.state() == java.util.concurrent.Future.State.SUCCESS
            ? Stage.FINAL_FLUSH : Stage.WAITING_FOR_CHUNK_WRITES;
    }

    void advance(WorldWorkBudget budget) {
        if (purpose == Purpose.SOURCE_SNAPSHOT && cancellation.requested()) cancel();
        if (!isPreparing()) return;
        if (interruption != null) {
            finishInterrupted();
            return;
        }

        try {
            requireCurrent();
            if (scheduledWrites == null) {
                try (var ignored = PerformanceTimer.start(purpose == Purpose.SOURCE_SNAPSHOT
                        ? PerformanceStage.RUNTIME_SNAPSHOT_FLUSH : PerformanceStage.RUNTIME_RELEASE)) {
                    entities.veiled$advanceLoads(budget);
                    if (!chunks.advance(budget)) return;
                }
                scheduledWrites = storage.veiled$chunkWritesSettled();
            }
            if (!scheduledWrites.isDone()) return;
            scheduledWrites.join();
            if (!budget.tryAction()) return;

            requireCurrent();
            finalFlush.run();
            requireChunkWritesSucceeded();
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
        if (pendingWrites.state() == java.util.concurrent.Future.State.FAILED) {
            var failure = pendingWrites.exceptionNow();
            if (interruption != failure) interruption.addSuppressed(failure);
        }
        retryable = interruption instanceof ContentChanged
            && pendingWrites.state() == java.util.concurrent.Future.State.SUCCESS
            && (scheduledWrites == null || scheduledWrites.state() == java.util.concurrent.Future.State.SUCCESS);
        if (purpose == Purpose.SOURCE_SNAPSHOT || retryable) release();
        ready.completeExceptionally(interruption);
    }

    void requireChunkWritesSucceeded() {
        storage.veiled$requireChunkWritesSucceeded();
    }

    void release() {
        if (released) return;
        level.noSave = noSave;
        EditorWorldMutationTracker.unprotect(level);
        released = true;
    }

    private void requireCurrent() {
        if (level.getServer().getLevel(level.dimension()) != level) {
            throw new IllegalStateException("Runtime detached while preparing storage flush: " + level.dimension().identifier());
        }
        if (EditorWorldMutationTracker.contentRevision(level) != contentRevision) throw new ContentChanged(level);
    }
}

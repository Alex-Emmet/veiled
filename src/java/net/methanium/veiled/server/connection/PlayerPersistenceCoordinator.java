package net.methanium.veiled.server.connection;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.methanium.veiled.Veiled;

public final class PlayerPersistenceCoordinator {
    private static final int MAX_REQUIRED_CHECKPOINTS = 64;

    public enum SavePurpose { VANILLA, RELEASE }

    public record PlayerSaveIdentity(UUID playerId, long connectionGeneration, long saveSequence) {}

    public record PlayerSaveReceipt(PlayerSaveIdentity identity, CompletionStage<Void> committed,
            CompletionStage<Void> workerFinished) {}

    @FunctionalInterface
    interface Writer {
        void write(DetachedPlayerTag data) throws IOException;
    }

    private static final class Save {
        final PlayerSaveIdentity identity;
        final DetachedPlayerTag data;
        final SavePurpose purpose;
        final CompletableFuture<Void> committed = new CompletableFuture<>();
        final CompletableFuture<Void> finished = new CompletableFuture<>();

        Save(PlayerSaveIdentity identity, DetachedPlayerTag data, SavePurpose purpose) {
            this.identity = identity;
            this.data = data;
            this.purpose = purpose;
        }

        PlayerSaveReceipt receipt() {
            return new PlayerSaveReceipt(identity, committed.minimalCompletionStage(), finished.minimalCompletionStage());
        }
    }

    private static final class Lane {
        final ArrayDeque<Save> queue = new ArrayDeque<>();
        Save writing;
        Save failed;
        boolean drainRetried;
    }

    private final Map<UUID, Lane> lanes = new HashMap<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(2, task -> {
        var thread = new Thread(task, "Veiled-Player-IO");
        thread.setDaemon(true);
        return thread;
    });
    private final Writer writer;
    private long sequence;
    private int required;
    private int running;
    private CompletableFuture<Void> drain;

    PlayerPersistenceCoordinator(Writer writer) {
        this.writer = writer;
    }

    public synchronized void repairBeforeUse(Runnable repair) {
        if (sequence != 0 || drain != null) throw new IllegalStateException("Player storage has already accepted saves");
        repair.run();
    }

    public Optional<PlayerSaveReceipt> submit(DetachedPlayerTag data, long generation, SavePurpose purpose) {
        Save save;
        Save superseded = null;
        synchronized (this) {
            if (drain != null) throw new IllegalStateException("Player storage is stopping");
            if (purpose == SavePurpose.RELEASE && !canSubmitRelease()) return Optional.empty();
            var lane = lanes.computeIfAbsent(data.playerId(), id -> new Lane());
            save = new Save(new PlayerSaveIdentity(data.playerId(), generation, ++sequence), data, purpose);
            var tail = lane.queue.peekLast();
            if (purpose == SavePurpose.VANILLA && tail != null && tail.purpose == SavePurpose.VANILLA) {
                superseded = lane.queue.removeLast();
            }
            if (purpose == SavePurpose.RELEASE) required++;
            lane.queue.addLast(save);
            schedule(lane);
        }
        if (superseded != null) {
            superseded.committed.completeExceptionally(new CancellationException("Replaced by a newer vanilla save"));
            superseded.finished.complete(null);
        }
        return Optional.of(save.receipt());
    }

    public synchronized boolean canSubmitRelease() {
        return drain == null && required < MAX_REQUIRED_CHECKPOINTS;
    }

    public synchronized Optional<DetachedPlayerTag> latestForLoad(UUID id) {
        var lane = lanes.get(id);
        if (lane == null) return Optional.empty();
        var latest = lane.queue.peekLast();
        if (latest == null) latest = lane.writing;
        if (latest == null) latest = lane.failed;
        return latest == null ? Optional.empty() : Optional.of(latest.data);
    }

    public synchronized PlayerSaveReceipt retry(PlayerSaveReceipt receipt) {
        var lane = lanes.get(receipt.identity().playerId());
        if (drain != null || lane == null || lane.failed == null || lane.failed.purpose != SavePurpose.RELEASE
                || !lane.failed.identity.equals(receipt.identity())) {
            throw new IllegalStateException("Required player checkpoint is no longer available: " + receipt.identity());
        }
        return retryFailed(lane).receipt();
    }

    private Save retryFailed(Lane lane) {
        var failed = lane.failed;
        var retry = new Save(failed.identity, failed.data, failed.purpose);
        lane.failed = null;
        lane.queue.addFirst(retry);
        schedule(lane);
        return retry;
    }

    private void schedule(Lane lane) {
        if (lane.writing != null || lane.queue.isEmpty()) return;
        if (lane.failed != null && lane.failed.purpose == SavePurpose.RELEASE) return;
        var save = lane.queue.removeFirst();
        lane.writing = save;
        running++;
        executor.execute(() -> write(lane, save));
    }

    private void write(Lane lane, Save save) {
        Throwable failure = null;
        try {
            writer.write(save.data);
        } catch (Throwable problem) {
            failure = problem;
            Veiled.LOGGER.error("Could not commit player save {}", save.identity, problem);
        }

        synchronized (this) {
            lane.writing = null;
            lane.failed = failure == null ? null : save;
            if (failure == null && save.purpose == SavePurpose.RELEASE) required--;
            if (drain != null && failure != null) retryDuringDrain(lane);
            schedule(lane);
            if (lane.writing == null && lane.queue.isEmpty() && lane.failed == null) {
                lanes.remove(save.identity.playerId(), lane);
            }
        }
        if (failure == null) save.committed.complete(null);
        else save.committed.completeExceptionally(failure);
        save.finished.complete(null);

        synchronized (this) {
            running--;
            finishDrain();
        }
    }

    public synchronized CompletionStage<Void> drain() {
        if (drain == null) {
            drain = new CompletableFuture<>();
            for (var lane : lanes.values()) {
                if (lane.failed != null && lane.writing == null) retryDuringDrain(lane);
            }
            finishDrain();
        }
        return drain.minimalCompletionStage();
    }

    private void retryDuringDrain(Lane lane) {
        if (!lane.drainRetried && lane.failed.purpose == SavePurpose.VANILLA && lane.queue.isEmpty()) {
            lane.drainRetried = true;
            retryFailed(lane);
        }
    }

    private void finishDrain() {
        if (drain == null || running != 0) return;
        executor.shutdown();
        if (lanes.isEmpty()) drain.complete(null);
        else drain.completeExceptionally(new IOException("Uncommitted player data for " + lanes.keySet()));
    }
}

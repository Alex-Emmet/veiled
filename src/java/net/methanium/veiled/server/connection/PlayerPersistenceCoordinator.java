package net.methanium.veiled.server.connection;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.Veiled;

public final class PlayerPersistenceCoordinator {
    private static final int MAX_REQUIRED_CHECKPOINTS = 64;
    private static final int MAX_VANILLA_LANES = 256;
    private static final long MAX_VANILLA_BYTES = 128L * 1024 * 1024;
    private static final int MAX_FINAL_SAVES = 64;
    private static final long MAX_FINAL_BYTES = 128L * 1024 * 1024;
    private static final long FINAL_ADMISSION_WAIT = TimeUnit.SECONDS.toNanos(5);
    private static final int WRITERS = 2;

    public enum SavePurpose { VANILLA, FINAL, RELEASE }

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
        int vanillaSaves;
    }

    private final Map<UUID, Lane> lanes = new HashMap<>();
    private final LinkedHashSet<Lane> ready = new LinkedHashSet<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(WRITERS, task -> {
        var thread = new Thread(task, "Veiled-Player-IO");
        thread.setDaemon(true);
        return thread;
    });
    private final Writer writer;
    private final int maximumVanillaLanes;
    private final long maximumVanillaBytes;
    private long sequence;
    private long vanillaBytes;
    private int vanillaLanes;
    private long finalBytes;
    private int finalSaves;
    private int required;
    private int running;
    private CompletableFuture<Void> drain;

    PlayerPersistenceCoordinator(Writer writer) {
        this(writer, MAX_VANILLA_LANES, MAX_VANILLA_BYTES);
    }

    PlayerPersistenceCoordinator(Writer writer, int maximumVanillaLanes, long maximumVanillaBytes) {
        if (maximumVanillaLanes <= 0 || maximumVanillaBytes <= 0)
            throw new IllegalArgumentException("Invalid vanilla player save budget");
        this.writer = writer;
        this.maximumVanillaLanes = maximumVanillaLanes;
        this.maximumVanillaBytes = maximumVanillaBytes;
    }

    public synchronized void repairBeforeUse(Runnable repair) {
        if (sequence != 0 || drain != null) throw new IllegalStateException("Player storage has already accepted saves");
        repair.run();
    }

    public Optional<PlayerSaveReceipt> submit(DetachedPlayerTag data, long generation, SavePurpose purpose) {
        Save save;
        Save superseded;
        synchronized (this) {
            long started = purpose == SavePurpose.FINAL ? System.nanoTime() : 0;
            Lane lane;
            Save obsoleteFailure;
            for (;;) {
                if (drain != null) throw new IllegalStateException("Player storage is stopping");
                lane = lanes.get(data.playerId());
                var tail = lane == null ? null : lane.queue.peekLast();
                superseded = tail != null && purpose != SavePurpose.RELEASE
                        && (tail.purpose == SavePurpose.VANILLA || purpose == SavePurpose.FINAL && tail.purpose == SavePurpose.FINAL)
                    ? tail : null;
                obsoleteFailure = lane != null && lane.failed != null && lane.failed.purpose != SavePurpose.RELEASE
                    ? lane.failed : null;
                long reclaimed = bytes(superseded, purpose) + bytes(obsoleteFailure, purpose);
                if (canAdmit(data, purpose, lane, reclaimed)) break;
                if (purpose != SavePurpose.FINAL || !waitForFinalCapacity(data, started)) return Optional.empty();
            }

            if (lane == null) {
                lane = new Lane();
                lanes.put(data.playerId(), lane);
            }
            if (superseded != null) {
                lane.queue.removeLast();
                releaseBudget(lane, superseded);
            }
            if (obsoleteFailure != null) {
                lane.failed = null;
                releaseBudget(lane, obsoleteFailure);
            }
            save = new Save(new PlayerSaveIdentity(data.playerId(), generation, ++sequence), data, purpose);
            switch (purpose) {
                case VANILLA -> {
                    if (lane.vanillaSaves++ == 0) vanillaLanes++;
                    vanillaBytes += data.estimatedBytes();
                }
                case FINAL -> {
                    finalSaves++;
                    finalBytes += data.estimatedBytes();
                }
                case RELEASE -> required++;
            }

            lane.queue.addLast(save);
            markReady(lane);
            dispatch();
            notifyAll();
        }
        if (superseded != null) {
            superseded.committed.completeExceptionally(new CancellationException("Replaced by a newer player save"));
            superseded.finished.complete(null);
        }
        return Optional.of(save.receipt());
    }

    private boolean waitForFinalCapacity(DetachedPlayerTag data, long started) {
        long remaining = FINAL_ADMISSION_WAIT - (System.nanoTime() - started);
        if (data.estimatedBytes() > MAX_FINAL_BYTES || remaining <= 0 || running == 0) return false;
        try {
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private boolean canAdmit(DetachedPlayerTag data, SavePurpose purpose, Lane lane, long reclaimed) {
        return switch (purpose) {
            case VANILLA -> (vanillaLanes < maximumVanillaLanes || lane != null && lane.vanillaSaves > 0)
                && data.estimatedBytes() <= maximumVanillaBytes - vanillaBytes + reclaimed;
            case FINAL -> (finalSaves < MAX_FINAL_SAVES || reclaimed > 0)
                && data.estimatedBytes() <= MAX_FINAL_BYTES - finalBytes + reclaimed;
            case RELEASE -> required < MAX_REQUIRED_CHECKPOINTS;
        };
    }

    private static long bytes(Save save, SavePurpose purpose) {
        return save != null && save.purpose == purpose ? save.data.estimatedBytes() : 0;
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
        markReady(lane);
        dispatch();
        return retry;
    }

    private void markReady(Lane lane) {
        if (lane.writing != null || lane.queue.isEmpty()) return;
        if (lane.failed != null && lane.failed.purpose == SavePurpose.RELEASE) return;
        ready.add(lane);
    }

    private void dispatch() {
        while (running < WRITERS && !ready.isEmpty()) {
            var lane = ready.removeFirst();
            var save = lane.queue.removeFirst();
            lane.writing = save;
            running++;
            executor.execute(() -> write(lane, save));
        }
    }

    private void releaseBudget(Lane lane, Save save) {
        switch (save.purpose) {
            case VANILLA -> {
                vanillaBytes -= save.data.estimatedBytes();
                if (--lane.vanillaSaves == 0) vanillaLanes--;
            }
            case FINAL -> {
                finalSaves--;
                finalBytes -= save.data.estimatedBytes();
            }
            case RELEASE -> required--;
        }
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
            boolean retainFailure = failure != null && (save.purpose == SavePurpose.RELEASE || lane.queue.isEmpty());
            if (retainFailure) lane.failed = save;
            else releaseBudget(lane, save);
            if (drain != null && retainFailure) retryDuringDrain(lane);
            markReady(lane);
            if (lane.writing == null && lane.queue.isEmpty() && lane.failed == null) {
                lanes.remove(save.identity.playerId(), lane);
            }
            notifyAll();
        }
        if (failure == null) save.committed.complete(null);
        else save.committed.completeExceptionally(failure);
        save.finished.complete(null);

        synchronized (this) {
            running--;
            dispatch();
            finishDrain();
            notifyAll();
        }
    }

    public synchronized CompletionStage<Void> drain() {
        if (drain == null) {
            drain = new CompletableFuture<>();
            for (var lane : lanes.values()) {
                if (lane.failed != null && lane.writing == null) retryDuringDrain(lane);
            }
            finishDrain();
            notifyAll();
        }
        return drain.minimalCompletionStage();
    }

    private void retryDuringDrain(Lane lane) {
        if (!lane.drainRetried && lane.failed.purpose != SavePurpose.RELEASE && lane.queue.isEmpty()) {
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

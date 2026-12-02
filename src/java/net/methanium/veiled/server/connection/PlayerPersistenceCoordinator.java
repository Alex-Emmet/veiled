package net.methanium.veiled.server.connection;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.Veiled;

public final class PlayerPersistenceCoordinator {
    private static final int MAX_REQUIRED_CHECKPOINTS = 64;
    private static final int MAX_VANILLA_LANES = 256;
    private static final long MAX_VANILLA_BYTES = 128L * 1024 * 1024;
    private static final int RECONNECT_RESERVES = 64;
    private static final long RETAINED_WATERMARK = 128L * 1024 * 1024;
    private static final int WRITERS = 2;

    public enum SavePurpose { VANILLA, FINAL, RELEASE }

    public record PlayerSaveIdentity(UUID playerId, long connectionGeneration, long saveSequence) {}

    public record PlayerSaveReceipt(PlayerSaveIdentity identity, CompletionStage<Void> committed,
            CompletionStage<Void> workerFinished) {}

    public static final class Reservation {
        private final UUID playerId;
        private final long generation;
        private boolean sealed;
        private RuntimeException captureFailure;
        private int snapshots;

        private Reservation(UUID playerId, long generation) {
            this.playerId = playerId;
            this.generation = generation;
        }

        public long generation() { return generation; }
    }

    public enum Phase { ACCEPTING, DRAINING, BLOCKED, SETTLED }

    public record CaptureFailure(UUID playerId, long generation, RuntimeException cause) {}

    public record Status(Phase phase, int reservations, int snapshots, int runningWriters, long retainedBytes,
            List<CaptureFailure> pendingCaptures, List<PlayerSaveIdentity> failedWrites) {
        public Status {
            pendingCaptures = List.copyOf(pendingCaptures);
            failedWrites = List.copyOf(failedWrites);
        }
    }

    @FunctionalInterface
    interface Writer {
        void write(DetachedPlayerTag data) throws IOException;
    }

    private static final class Save {
        final PlayerSaveIdentity identity;
        final DetachedPlayerTag data;
        final SavePurpose purpose;
        final Reservation reservation;
        boolean retry;
        final CompletableFuture<Void> committed = new CompletableFuture<>();
        final CompletableFuture<Void> finished = new CompletableFuture<>();

        Save(PlayerSaveIdentity identity, DetachedPlayerTag data, SavePurpose purpose, Reservation reservation) {
            this.identity = identity;
            this.data = data;
            this.purpose = purpose;
            this.reservation = reservation;
        }

        PlayerSaveReceipt receipt() {
            return new PlayerSaveReceipt(identity, committed.minimalCompletionStage(), finished.minimalCompletionStage());
        }
    }

    private static final class Lane {
        final ArrayDeque<Save> queue = new ArrayDeque<>();
        Save writing;
        Save failed;
        int vanillaSaves;
    }

    private final Map<UUID, Lane> lanes = new HashMap<>();
    private final LinkedHashSet<Lane> ready = new LinkedHashSet<>();
    private final Map<Long, Reservation> reservations = new HashMap<>();
    private final Map<UUID, Reservation> captureOwners = new HashMap<>();
    private final ScheduledExecutorService executor = Executors.newScheduledThreadPool(WRITERS, task -> {
        var thread = new Thread(task, "Veiled-Player-IO");
        thread.setDaemon(true);
        return thread;
    });
    private final Writer writer;
    private final int maximumVanillaLanes;
    private final long maximumVanillaBytes;
    private final int reconnectReserves;
    private final long retainedWatermark;
    private long sequence;
    private long vanillaBytes;
    private int vanillaLanes;
    private long retainedBytes;
    private int snapshots;
    private boolean admissionClosed;
    private boolean retryScheduled;
    private int required;
    private int running;
    private CompletableFuture<Void> drain;

    PlayerPersistenceCoordinator(Writer writer) {
        this(writer, MAX_VANILLA_LANES, MAX_VANILLA_BYTES, RECONNECT_RESERVES, RETAINED_WATERMARK);
    }

    PlayerPersistenceCoordinator(Writer writer, int maximumVanillaLanes, long maximumVanillaBytes,
            int reconnectReserves, long retainedWatermark) {
        if (maximumVanillaLanes <= 0 || maximumVanillaBytes <= 0 || reconnectReserves < 0 || retainedWatermark <= 0) {
            throw new IllegalArgumentException("Invalid player save budget");
        }
        this.writer = writer;
        this.maximumVanillaLanes = maximumVanillaLanes;
        this.maximumVanillaBytes = maximumVanillaBytes;
        this.reconnectReserves = reconnectReserves;
        this.retainedWatermark = retainedWatermark;
    }

    public synchronized void repairBeforeUse(Runnable repair) {
        if (sequence != 0 || drain != null) throw new IllegalStateException("Player storage has already accepted saves");
        repair.run();
    }

    public synchronized Optional<Reservation> tryReserve(UUID playerId, long generation, int supportedPlayers) {
        if (admissionClosed || retainedBytes >= retainedWatermark
                || reservations.size() >= (long) supportedPlayers + reconnectReserves
                || reservations.containsKey(generation)
                || reservations.values().stream().anyMatch(other -> other.playerId.equals(playerId)
                    && (other.captureFailure != null || !other.sealed && captureOwners.get(playerId) != other))) {
            return Optional.empty();
        }
        var reservation = new Reservation(playerId, generation);
        reservations.put(generation, reservation);
        return Optional.of(reservation);
    }

    public synchronized boolean claimCapture(Reservation reservation) {
        if (reservations.get(reservation.generation) != reservation || reservation.sealed || admissionClosed
                || reservations.values().stream().anyMatch(other -> other != reservation
                    && other.playerId.equals(reservation.playerId) && other.captureFailure != null)) return false;
        return captureOwners.computeIfAbsent(reservation.playerId, ignored -> reservation) == reservation;
    }

    public synchronized void sealCapture(Reservation reservation) {
        if (reservations.get(reservation.generation) != reservation) return;
        reservation.sealed = true;
        captureOwners.remove(reservation.playerId, reservation);
        releaseReservation(reservation);
        finishDrain();
    }

    public synchronized void captureFailed(Reservation reservation, RuntimeException failure) {
        if (reservations.get(reservation.generation) != reservation) throw new IllegalStateException("Unknown final save reservation");
        reservation.captureFailure = failure;
    }

    public PlayerSaveReceipt submitFinal(Reservation reservation, DetachedPlayerTag data) {
        return submit(data, reservation.generation, SavePurpose.FINAL, reservation).orElseThrow();
    }

    public Optional<PlayerSaveReceipt> submit(DetachedPlayerTag data, long generation, SavePurpose purpose) {
        if (purpose == SavePurpose.FINAL) throw new IllegalArgumentException("Final saves require a reservation");
        return submit(data, generation, purpose, null);
    }

    private Optional<PlayerSaveReceipt> submit(DetachedPlayerTag data, long generation, SavePurpose purpose,
            Reservation reservation) {
        Save save;
        Save superseded;
        synchronized (this) {
            if (reservation != null) {
                if (reservations.get(generation) != reservation || !data.playerId().equals(reservation.playerId)
                        || (reservation.sealed ? reservation.captureFailure == null : captureOwners.get(data.playerId()) != reservation)) {
                    throw new IllegalStateException("Final save does not own player " + data.playerId());
                }
            } else if (drain != null) {
                throw new IllegalStateException("Player storage is stopping");
            }

            var lane = lanes.get(data.playerId());
            var tail = lane == null ? null : lane.queue.peekLast();
            superseded = tail != null && purpose != SavePurpose.RELEASE
                    && (tail.purpose == SavePurpose.VANILLA || purpose == SavePurpose.FINAL && tail.purpose == SavePurpose.FINAL)
                ? tail : null;
            var failure = lane == null ? null : lane.failed;
            var obsoleteFailure = failure != null && (failure.purpose == SavePurpose.VANILLA
                    || failure.purpose == SavePurpose.FINAL && purpose == SavePurpose.FINAL && lane.queue.isEmpty())
                ? failure : null;
            if (purpose == SavePurpose.VANILLA) {
                long reclaimed = bytes(superseded, purpose) + bytes(obsoleteFailure, purpose);
                if (vanillaLanes >= maximumVanillaLanes && (lane == null || lane.vanillaSaves == 0)
                        || data.estimatedBytes() > Math.min(maximumVanillaBytes - vanillaBytes,
                            retainedWatermark - retainedBytes) + reclaimed) return Optional.empty();
            }
            if (purpose == SavePurpose.RELEASE && required >= MAX_REQUIRED_CHECKPOINTS) return Optional.empty();

            if (lane == null) {
                lane = new Lane();
                lanes.put(data.playerId(), lane);
            }
            save = new Save(new PlayerSaveIdentity(data.playerId(), generation, ++sequence), data, purpose, reservation);
            retainedBytes += data.estimatedBytes();
            snapshots++;
            switch (purpose) {
                case VANILLA -> {
                    if (lane.vanillaSaves++ == 0) vanillaLanes++;
                    vanillaBytes += data.estimatedBytes();
                }
                case FINAL -> {
                    reservation.snapshots++;
                    reservation.captureFailure = null;
                }
                case RELEASE -> required++;
            }

            if (superseded != null) {
                lane.queue.removeLast();
                releaseBudget(lane, superseded);
            }
            if (obsoleteFailure != null) {
                lane.failed = null;
                releaseBudget(lane, obsoleteFailure);
            }
            lane.queue.addLast(save);
            markReady(lane);
            dispatch();
        }
        if (superseded != null) {
            superseded.committed.completeExceptionally(new CancellationException("Replaced by a newer player save"));
            superseded.finished.complete(null);
        }
        return Optional.of(save.receipt());
    }

    private void releaseReservation(Reservation reservation) {
        if (reservation.sealed && reservation.captureFailure == null && reservation.snapshots == 0) {
            reservations.remove(reservation.generation, reservation);
        }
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
        if (lane == null || lane.failed == null || lane.failed.purpose != SavePurpose.RELEASE
                || !lane.failed.identity.equals(receipt.identity())) {
            throw new IllegalStateException("Required player checkpoint is no longer available: " + receipt.identity());
        }
        return retryFailed(lane).receipt();
    }

    private Save retryFailed(Lane lane) {
        var failed = lane.failed;
        var retry = new Save(failed.identity, failed.data, failed.purpose, failed.reservation);
        retry.retry = true;
        lane.failed = null;
        lane.queue.addFirst(retry);
        markReady(lane);
        dispatch();
        return retry;
    }

    private void markReady(Lane lane) {
        if (lane.writing != null || lane.queue.isEmpty()) return;
        if (lane.failed != null && lane.failed.purpose != SavePurpose.VANILLA) return;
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
        retainedBytes -= save.data.estimatedBytes();
        snapshots--;
        switch (save.purpose) {
            case VANILLA -> {
                vanillaBytes -= save.data.estimatedBytes();
                if (--lane.vanillaSaves == 0) vanillaLanes--;
            }
            case FINAL -> {
                save.reservation.snapshots--;
                releaseReservation(save.reservation);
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
            if (!save.retry) Veiled.LOGGER.error("Could not commit player save {}", save.identity, problem);
        }

        synchronized (this) {
            lane.writing = null;
            boolean retainFailure = failure != null && (save.purpose != SavePurpose.VANILLA || lane.queue.isEmpty());
            if (retainFailure) lane.failed = save;
            else releaseBudget(lane, save);
            markReady(lane);
            if (lane.writing == null && lane.queue.isEmpty() && lane.failed == null) {
                lanes.remove(save.identity.playerId(), lane);
            }
            if (retainFailure) scheduleRetry();
        }
        if (failure == null) save.committed.complete(null);
        else save.committed.completeExceptionally(failure);
        save.finished.complete(null);

        synchronized (this) {
            running--;
            dispatch();
            finishDrain();
        }
    }

    public synchronized void closeAdmission() {
        admissionClosed = true;
    }

    public synchronized CompletionStage<Void> drain() {
        if (drain == null) {
            closeAdmission();
            drain = new CompletableFuture<>();
            scheduleRetry();
            finishDrain();
        }
        return drain.minimalCompletionStage();
    }

    public synchronized Status status() {
        var captures = reservations.values().stream().filter(reservation -> reservation.captureFailure != null)
            .map(reservation -> new CaptureFailure(reservation.playerId, reservation.generation, reservation.captureFailure)).toList();
        var failed = lanes.values().stream().filter(lane -> lane.failed != null)
            .map(lane -> lane.failed.identity).toList();
        var phase = drain != null && drain.isDone() ? Phase.SETTLED
            : !captures.isEmpty() || !failed.isEmpty() ? Phase.BLOCKED
            : drain != null ? Phase.DRAINING : Phase.ACCEPTING;
        return new Status(phase, reservations.size(), snapshots, running, retainedBytes, captures, failed);
    }

    private void scheduleRetry() {
        if (retryScheduled || lanes.values().stream().noneMatch(this::shouldRetry)) return;
        retryScheduled = true;
        executor.schedule(this::retryOwned, 1, TimeUnit.SECONDS);
    }

    private boolean shouldRetry(Lane lane) {
        return lane.failed != null && lane.writing == null
            && (drain != null || lane.failed.purpose == SavePurpose.FINAL);
    }

    private synchronized void retryOwned() {
        retryScheduled = false;
        for (var lane : lanes.values()) {
            if (shouldRetry(lane)) retryFailed(lane);
        }
    }

    private void finishDrain() {
        if (drain == null || running != 0 || !lanes.isEmpty() || !reservations.isEmpty()) return;
        executor.shutdown();
        drain.complete(null);
    }
}

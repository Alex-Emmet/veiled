package net.methanium.veiled.server;

import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

import net.methanium.veiled.server.lifecycle.ShutdownDeadline;

import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.lifecycle.ActiveMatch;

import net.methanium.veiled.server.runtime.RetryPolicy;

import net.methanium.veiled.server.match.*;

import java.util.List;
import java.util.Map;

import net.methanium.veiled.game.session.state.DetachedMatchCleanup;
import net.methanium.veiled.game.session.state.ShutdownProgress;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;

import net.methanium.veiled.server.GameManager.FailedStartCleanupStatus;
import net.methanium.veiled.server.GameManager.AncillaryCleanupStatus;

public final class MatchShutdownCoordinator {
    private static final int MAX_RETAINED_JOURNAL_FAILURES = 32;
    private static final int DETACHED_CLEANUP_CAPACITY = Math.max(1, Integer.getInteger("veiled.detachedCleanupCapacity", 8));
    private static final long DETACHED_SNAPSHOT_WATERMARK = Math.max(1, Long.getLong("veiled.detachedSnapshotBytes", 64L << 20));

    private MatchShutdownPorts.Ports ports;
    private final LongSupplier clock;
    PendingFailedStartCleanup pendingFailedStartCleanup;
    final Map<MatchId, PendingDetachedCleanup> pendingDetachedCleanups = new java.util.LinkedHashMap<>();
    private final java.util.SequencedMap<MatchId, AncillaryCleanupStatus> journalFailures = new java.util.LinkedHashMap<>();
    int finishRetryFailures;
    long finishRetryNotBeforeTick;
    private boolean waitingPublicationPending;
    private DetachedStorageDrain detachedStorage;
    private PendingRelease pendingTermination;
    ShutdownFaultInjector faultInjector = stage -> {};

    @FunctionalInterface
    interface ShutdownFaultInjector { void before(MatchShutdownStage stage); }

    private static final class PendingRelease {
        final MatchId matchId;
        final GameSession session;
        final RuntimeMap runtimeMap;
        final ActiveMatch active;
        MatchShutdownStage stage = MatchShutdownStage.TERMINAL_PREPARATION;
        DetachedMatchCleanup detachedCleanup;
        String lastFailure;
        net.methanium.veiled.server.recap.ServerRecapDelivery.CaptureReceipt recap;
        final MatchShutdownPorts.TerminationAdmission admission = new MatchShutdownPorts.TerminationAdmission();

        PendingRelease(MatchId matchId, GameSession session, RuntimeMap runtimeMap, ActiveMatch active) {
            this.matchId = matchId;
            this.session = session;
            this.runtimeMap = runtimeMap;
            this.active = active;
        }
    }

    void requestTermination(GameSession session) {
        if (ports.runtime().session() != session) return;
        if (ports.runtime().pending())
            throw new IllegalStateException("Settle startup ownership before live termination");
        if (pendingTermination != null && pendingTermination.session != session)
            throw new IllegalStateException("Another match already owns termination state");
        if (pendingTermination == null) {
            var active = ports.runtime().active();
            pendingTermination = new PendingRelease(session.matchId(), session, active.runtimeMap(), active);
            session.matchEnd().admitTermination();
        }
    }

    boolean terminationRequested(GameSession session) {
        return pendingTermination != null && pendingTermination.session.matchId().equals(session.matchId());
    }

    void requireNoTermination() {
        if (pendingTermination != null) throw new IllegalStateException("Match termination remains pending");
    }

    void tickTermination(long tick) {
        if (!ports.runtime().pending()) {
            var active = ports.runtime().session();
            if (active != null && (active.finished() || terminationRequested(active))) tryFinishAutomatically(active, tick);
        }
        retryWaitingPublication();
    }

    public java.util.Optional<MatchTerminationStatus> terminationStatus() {
        if (pendingTermination == null) return java.util.Optional.empty();
        return java.util.Optional.of(new MatchTerminationStatus(pendingTermination.session.matchId(),
            pendingTermination.stage, finishRetryFailures,
            Math.max(0, finishRetryNotBeforeTick - ports.runtime().tick()), pendingTermination.lastFailure));
    }
    static final class PendingDetachedCleanup {
        private final DetachedMatchCleanup cleanup;
        private final long queuedAtTick;
        private int failures;
        private long nextAttemptTick;
        private long lastLogTick;
        private String lastFailure;

        private PendingDetachedCleanup(DetachedMatchCleanup cleanup, long queuedAtTick) {
            this.cleanup = cleanup;
            this.queuedAtTick = queuedAtTick;
            this.nextAttemptTick = queuedAtTick + RetryPolicy.ANCILLARY_INITIAL_TICKS;
        }
    }
    static final class PendingFailedStartCleanup {
        private final PendingRelease release;
        private final RuntimeCreation creation;
        private final CompletableFuture<Void> preparationFinished;
        private final long queuedAtTick;
        private int failures;
        private long nextAttemptTick;
        private long lastLogTick;
        private String lastFailure;

        private PendingFailedStartCleanup(MatchId matchId, GameSession session, RuntimeMap runtimeMap,
                long queuedAtTick, ActiveMatch activated, RuntimeCreation creation, CompletableFuture<Void> preparationFinished) {
            release = new PendingRelease(matchId, session, runtimeMap, activated);
            if (runtimeMap == null) release.stage = MatchShutdownStage.COMPLETE;
            this.creation = creation;
            this.preparationFinished = preparationFinished;
            this.queuedAtTick = queuedAtTick;
            nextAttemptTick = queuedAtTick + RetryPolicy.FAILED_START_INITIAL_TICKS;
        }

        private String runtimeId() {
            if (release.runtimeMap != null) return release.runtimeMap.runtimeId();
            return creation == null ? "roster preparation" : creation.runtimeId();
        }
    }
    record FailedStartCleanupAttempt(boolean complete, RuntimeException failure) {}

    MatchShutdownCoordinator() { this(System::nanoTime); }

    MatchShutdownCoordinator(LongSupplier clock) {
        this.clock = clock;
    }

    private BooleanSupplier participantAllowance() {
        PreparationLimits limits = ports.worlds().preparationLimits();
        long start = clock.getAsLong();
        return new BooleanSupplier() {
            private int attempted;

            public boolean getAsBoolean() {
                if (attempted >= limits.participantsPerTick()
                        || attempted > 0 && clock.getAsLong() - start >= limits.participantNanosPerTick()) return false;
                attempted++;
                return true;
            }
        };
    }
    void bind(MatchShutdownPorts.Ports ports) {
        if (this.ports != null) throw new IllegalStateException("Shutdown inputs already bound");
        this.ports = java.util.Objects.requireNonNull(ports);
    }

    RuntimeException cleanupFailedStart(MatchId matchId, GameSession session, RuntimeMap runtime, long tick,
            net.methanium.veiled.server.lifecycle.ActiveMatch activated) {
        return cleanupFailedStart(matchId, session, runtime, tick, activated, null, null);
    }

    RuntimeException cleanupFailedStart(MatchId matchId, GameSession session, RuntimeMap runtime, long tick,
            ActiveMatch activated, RuntimeCreation creation, CompletableFuture<Void> preparationFinished) {
        if (runtime == null && creation == null && (preparationFinished == null || preparationFinished.isDone())) return null;
        var pending = new PendingFailedStartCleanup(matchId, session, runtime, tick, activated, creation, preparationFinished);
        pendingFailedStartCleanup = pending;
        FailedStartCleanupAttempt attempt = attemptFailedStartCleanup(pending);
        if (attempt.complete()) pendingFailedStartCleanup = null;
        if (!attempt.complete() && attempt.failure() != null) {
            pending.failures = 1;
            pending.nextAttemptTick = tick + RetryPolicy.failedStartDelay(pending.failures);
            pending.lastFailure = summarizeFailure(attempt.failure());
            pending.lastLogTick = tick;
            pendingFailedStartCleanup = pending;
            net.methanium.veiled.Veiled.LOGGER.error(
                "Match {} failed to start; runtime {} remains owned by the failed-start cleanup queue",
                matchId, pending.runtimeId(), attempt.failure());
        }
        if (!attempt.complete() && attempt.failure() == null) pending.nextAttemptTick = tick + 1;
        return attempt.failure();
    }

    private void advanceSessionRelease(GameSession finished, BooleanSupplier mayStartParticipant, boolean shuttingDown) {
        if (ports.runtime().session() != finished) return;
        requestTermination(finished);
        var pending = pendingTermination;
        try {
            pending.admission.advance(ports.presentation(), pending.active);
            faultInjector.before(pending.stage);
            advanceRelease(pending, mayStartParticipant, true, shuttingDown);
        } catch (RuntimeException failure) {
            pending.lastFailure = summarizeFailure(failure);
            net.methanium.veiled.Veiled.LOGGER.error("Match {} shutdown failed at stage {}",
                finished.matchId(), pending.stage, failure);
            throw failure;
        }
    }

    private void advanceRelease(PendingRelease pending, BooleanSupplier mayStartParticipant, boolean live, boolean shuttingDown) {
        switch (pending.stage) {
            case TERMINAL_PREPARATION -> {
                if (pending.session != null && !pending.session.prepareRelease(ports.runtime().tick(), null)) return;
                pending.stage = MatchShutdownStage.SESSION_RELEASE;
            }
            case SESSION_RELEASE -> {
                var session = pending.session;
                if (session != null) {
                    if (live && pending.recap == null) {
                        pending.recap = java.util.Objects.requireNonNull(ports.presentation().capture(session));
                        try {
                            ports.presentation().captureReference(session);
                        } catch (RuntimeException failure) {
                            net.methanium.veiled.Veiled.LOGGER.warn("Could not freeze reference for {}", pending.matchId, failure);
                        }
                    }
                    ShutdownProgress progress = session.attemptShutdown(mayStartParticipant);
                    if (!progress.worldReleaseReady()) {
                        RuntimeException failure = appendFailure(progress.worldFailure(), progress.ancillaryFailure());
                        if (failure != null) throw failure;
                        return;
                    }
                    pending.detachedCleanup = session.detachedShutdownCleanup();
                }
                pending.stage = MatchShutdownStage.OBSERVER_EVACUATION;
            }
            case OBSERVER_EVACUATION -> {
                if (ports.worlds().evacuate(pending.matchId)) pending.stage = MatchShutdownStage.PORTAL_RELEASE;
            }
            case PORTAL_RELEASE -> {
                var active = pending.active;
                if (pending.session != null && pending.session.host() instanceof
                        net.methanium.veiled.server.match.MinecraftMatchHost host) {
                    if (!host.retireCartography().isDone()) return;
                    host.releaseLanternLights();
                }
                if (active != null) active.audioDevices().close();
                if (active != null && active.portalStates() != null) active.portalStates().release();
                if (active != null && active.portalAccess() != null) active.portalAccess().release();
                pending.stage = MatchShutdownStage.LOCATOR_RESTORE;
            }
            case LOCATOR_RESTORE -> {
                ports.worlds().restoreLocator(pending.runtimeMap);
                pending.stage = MatchShutdownStage.WORLD_RELEASE;
            }
            case WORLD_RELEASE -> {
                boolean released = shuttingDown ? ports.worlds().advanceShutdownRelease(pending.runtimeMap)
                    : ports.worlds().advanceRelease(pending.runtimeMap);
                if (released) pending.stage = MatchShutdownStage.LOBBY_PUBLICATION;
            }
            case LOBBY_PUBLICATION -> {
                if (pending.detachedCleanup != null) queueOrCompleteDetachedCleanup(pending.detachedCleanup, ports.runtime().tick());
                if (live) {
                    ports.presentation().recordEnded(pending.matchId.value());
                    ports.runtime().retire(pending.active);
                    waitingPublicationPending = true;
                    pendingTermination = null;
                }
                pending.stage = MatchShutdownStage.COMPLETE;
                if (live) {
                    publishWaitingState();
                    ports.presentation().verifyWaiting();
                }
            }
            case COMPLETE -> { }
        }
    }

    private void publishWaitingState() {
        ports.presentation().publishWaiting();
        waitingPublicationPending = false;
    }

    void retryWaitingPublication() {
        if (!waitingPublicationPending) return;
        if (pendingFailedStartCleanup != null) return;
        if (ports.runtime().session() != null || ports.runtime().pending()) {
            waitingPublicationPending = false;
            return;
        }
        try {
            publishWaitingState();
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Waiting-state publication remains pending", failure);
        }
    }

    private void queueOrCompleteDetachedCleanup(DetachedMatchCleanup cleanup, long tick) {
        PendingDetachedCleanup pending = new PendingDetachedCleanup(cleanup, tick);
        if (cleanup.settled()) {
            recordJournalFailure(pending, tick);
            return;
        }
        if (pendingDetachedCleanups.putIfAbsent(cleanup.matchId(), pending) == null) cleanup.start();
    }

    private synchronized boolean recordJournalFailure(PendingDetachedCleanup pending, long tick) {
        var failure = pending.cleanup.journalFailure();
        if (failure == null) return false;
        var status = new AncillaryCleanupStatus(pending.cleanup.matchId(), pending.failures + 1,
            Math.max(0L, tick - pending.queuedAtTick), 0, List.of(), summarizeFailure(failure),
            pending.cleanup.journalStatus());
        journalFailures.put(status.matchId(), status);
        if (journalFailures.size() > MAX_RETAINED_JOURNAL_FAILURES) journalFailures.pollFirstEntry();
        net.methanium.veiled.Veiled.LOGGER.error("Journal shutdown failed for match {}: {}",
            status.matchId(), status.journal(), failure);
        return true;
    }

    FailedStartCleanupAttempt attemptFailedStartCleanup(PendingFailedStartCleanup pending) {
        return attemptFailedStartCleanup(pending, participantAllowance(), false);
    }

    private FailedStartCleanupAttempt attemptFailedStartCleanup(PendingFailedStartCleanup pending,
            BooleanSupplier mayStartParticipant, boolean shuttingDown) {
        try {
            if (pending.preparationFinished != null && !pending.preparationFinished.isDone()) return new FailedStartCleanupAttempt(false, null);
            if (pending.creation != null && pending.release.runtimeMap == null) pending.creation.cancel();
            advanceRelease(pending.release, mayStartParticipant, false, shuttingDown);
            if (pending.creation != null) {
                var settlement = pending.creation.settled();
                if (!settlement.isDone()) return new FailedStartCleanupAttempt(false, null);
                settlement.join();
            }
            return new FailedStartCleanupAttempt(pending.release.stage == MatchShutdownStage.COMPLETE, null);
        } catch (RuntimeException failure) {
            return new FailedStartCleanupAttempt(false, failure);
        }
    }

    void retryFailedStartCleanup(long tick) {
        PendingFailedStartCleanup pending = pendingFailedStartCleanup;
        if (pending == null || tick < pending.nextAttemptTick) return;
        FailedStartCleanupAttempt attempt = attemptFailedStartCleanup(pending);
        if (attempt.complete()) {
            pendingFailedStartCleanup = null;
            net.methanium.veiled.Veiled.LOGGER.info(
                "Completed cleanup of failed match startup {} runtime {} after {} retry failure(s)",
                pending.release.matchId, pending.runtimeId(), pending.failures);
            if (attempt.failure() != null) net.methanium.veiled.Veiled.LOGGER.warn(
                "Failed-start runtime {} was released, but ancillary cleanup remains pending",
                pending.runtimeId(), attempt.failure());
            return;
        }
        if (attempt.failure() == null) {
            pending.nextAttemptTick = tick + 1;
            return;
        }
        pending.failures++;
        long delay = RetryPolicy.failedStartDelay(pending.failures);
        pending.nextAttemptTick = tick + delay;
        pending.lastFailure = summarizeFailure(attempt.failure());
        if (RetryPolicy.shouldLog(pending.failures, tick, pending.lastLogTick)) {
            pending.lastLogTick = tick;
            net.methanium.veiled.Veiled.LOGGER.error(
                "Failed-start cleanup for match {} runtime {} failed on retry {}; next retry in {} ticks",
                pending.release.matchId, pending.runtimeId(), pending.failures, delay, attempt.failure());
        }
    }

    public static String summarizeFailure(Throwable failure) {
        if (failure == null) return "unknown failure";
        String message = failure.getMessage();
        return failure.getClass().getSimpleName()
            + (message == null || message.isBlank() ? "" : ": " + message);
    }

    void retryDetachedCleanups(long tick) {
        var iterator = pendingDetachedCleanups.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            PendingDetachedCleanup retry = entry.getValue();
            boolean attemptFinished = retry.cleanup.ready();
            RuntimeException failure = attemptFinished ? retry.cleanup.poll() : null;
            if (retry.cleanup.settled()) {
                iterator.remove();
                if (!recordJournalFailure(retry, tick)) net.methanium.veiled.Veiled.LOGGER.info(
                    "Completed deferred shutdown cleanup for match {} after {} failed attempt(s) and {} ticks",
                    retry.cleanup.matchId(), retry.failures, tick - retry.queuedAtTick);
                continue;
            }
            if (retry.cleanup.inFlight()) continue;
            if (!attemptFinished) {
                if (tick >= retry.nextAttemptTick) retry.cleanup.start();
                continue;
            }
            retry.failures++;
            retry.nextAttemptTick = tick + RetryPolicy.ancillaryDelay(retry.failures);
            retry.lastFailure = summarizeFailure(failure);
            if (RetryPolicy.shouldLog(retry.failures, tick, retry.lastLogTick)) {
                retry.lastLogTick = tick;
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Deferred shutdown cleanup for match {} is still failing after {} attempt(s); pending={}, next retry in {} ticks",
                    retry.cleanup.matchId(), retry.failures, retry.cleanup.pendingSteps(),
                    retry.nextAttemptTick - tick, failure);
            }
        }
    }

    void tryFinishAutomatically(GameSession active, long tick) {
        if (tick < finishRetryNotBeforeTick) return;
        try {
            advanceSessionRelease(active, participantAllowance(), false);
            finishRetryFailures = 0;
            finishRetryNotBeforeTick = 0;
        } catch (RuntimeException failure) {
            if (ports.runtime().active() == null || ports.runtime().active().session() != active) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Match {} ended with a post-release cleanup failure", active.matchId(), failure);
                finishRetryFailures = 0;
                finishRetryNotBeforeTick = 0;
                return;
            }
            finishRetryFailures++;
            long delay = RetryPolicy.finishDelay(finishRetryFailures);
            finishRetryNotBeforeTick = tick + delay;
            net.methanium.veiled.Veiled.LOGGER.error(
                "Could not finish match {} on attempt {}; runtime remains owned and cleanup will retry in {} ticks",
                active.matchId(), finishRetryFailures, delay, failure);
        }
    }

    public java.util.Optional<FailedStartCleanupStatus> failedStartCleanupStatus() {
        PendingFailedStartCleanup pending = pendingFailedStartCleanup;
        if (pending == null) return java.util.Optional.empty();
        long now = ports.runtime().tick();
        return java.util.Optional.of(new FailedStartCleanupStatus(pending.release.matchId,
            pending.runtimeId(), pending.failures, Math.max(0L, now - pending.queuedAtTick),
            Math.max(0L, pending.nextAttemptTick - now), pending.lastFailure));
    }

    public synchronized List<AncillaryCleanupStatus> ancillaryCleanupStatuses() {
        long tick = ports.runtime().tick();
        var statuses = new java.util.ArrayList<AncillaryCleanupStatus>(journalFailures.values());
        for (var retry : pendingDetachedCleanups.values()) {
            var journalFailure = retry.cleanup.journalFailure();
            statuses.add(new AncillaryCleanupStatus(retry.cleanup.matchId(), retry.failures,
                Math.max(0L, tick - retry.queuedAtTick), Math.max(0L, retry.nextAttemptTick - tick),
                retry.cleanup.pendingSteps(), journalFailure == null ? retry.lastFailure : summarizeFailure(journalFailure),
                retry.cleanup.journalStatus()));
        }
        return List.copyOf(statuses);
    }

    public boolean blocksNewMatch() {
        return pendingTermination != null || pendingFailedStartCleanup != null
            || pendingDetachedCleanups.values().stream().anyMatch(pending -> pending.cleanup.ownsJournalResource())
            || ports.worlds().cleanupPending();
    }

    public boolean hasDetachedCleanup() { return !pendingDetachedCleanups.isEmpty(); }

    public boolean detachedCleanupCapacityAvailable() {
        return pendingDetachedCleanups.size() < DETACHED_CLEANUP_CAPACITY
            && pendingDetachedCleanups.values().stream().mapToLong(pending -> pending.cleanup.estimatedSnapshotBytes())
                .sum() < DETACHED_SNAPSHOT_WATERMARK;
    }

    public boolean hasPendingCleanup() { return blocksNewMatch() || hasDetachedCleanup(); }

    public int retryCleanupNow() {
        int attempted = 0;
        long tick = ports.runtime().tick();
        if (pendingTermination != null) {
            finishRetryNotBeforeTick = tick;
            tickTermination(tick);
            attempted++;
        }
        if (pendingFailedStartCleanup != null) {
            pendingFailedStartCleanup.nextAttemptTick = tick;
            retryFailedStartCleanup(tick);
            attempted++;
        }
        if (!pendingDetachedCleanups.isEmpty()) {
            pendingDetachedCleanups.values().forEach(retry -> retry.nextAttemptTick = tick);
            int before = pendingDetachedCleanups.size();
            retryDetachedCleanups(tick);
            attempted += before;
        }
        try {
            attempted += ports.worlds().retryEditors();
        } catch (RuntimeException exception) {
            net.methanium.veiled.Veiled.LOGGER.error("Manual deferred map-world cleanup failed", exception);
        }
        try {
            attempted += ports.worlds().retryPreviews();
        } catch (RuntimeException exception) {
            net.methanium.veiled.Veiled.LOGGER.error("Manual deferred preview cleanup failed", exception);
        }
        return attempted;
    }

    public boolean terminateFailedResolution() {
        GameSession active = ports.runtime().session();
        if (active == null || active.resolution().status()
                != net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED) return false;
        active.audit("admin_terminate_failed_resolution", active.resolution().failure());
        return stopGame();
    }

    public boolean stopGame() {
        if (ports.runtime().pending()) {
            ports.runtime().cancelPending();
            return true;
        }
        GameSession active = ports.runtime().session();
        if (active == null) return false;
        requestTermination(active);
        tryFinishAutomatically(active, ports.runtime().tick());
        return true;
    }

    public int pendingDetachedCleanupCount() { return pendingDetachedCleanups.size(); }
    public boolean waitingPublicationPending() { return waitingPublicationPending; }
    DetachedStorageDrain detachedStorage() { return detachedStorage; }

    DrainOutcome shutdown(ShutdownDeadline deadline) {
        RuntimeException failure = null;
        boolean editorSettled = false;
        try {
            if (settleStartupForShutdown()) {
                var active = ports.runtime().session();
                if (active != null) {
                    requestTermination(active);
                    pendingTermination.admission.advance(ports.presentation(), pendingTermination.active);
                    do {
                        if (!prepareReleaseForShutdown(pendingTermination, deadline)) break;
                        var before = pendingTermination.stage;
                        advanceSessionRelease(active, shutdownParticipantAllowance(deadline), true);
                        if (deadline.expired() || pendingTermination != null && before == pendingTermination.stage
                                && !awaitReleaseProgress(pendingTermination, deadline)) break;
                    } while (ports.runtime().session() == active);
                }
            }
        } catch (RuntimeException exception) {
            failure = exception;
        }
        try {
            cleanupFailedStartOnShutdown(deadline);
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        try {
            editorSettled = ports.worlds().shutdownEditors(deadline);
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        try {
            editorSettled = ports.worlds().clearPreviews(deadline) && editorSettled;
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        var deferred = new java.util.ArrayList<CompletableFuture<Void>>();
        long shutdownTick = ports.runtime().tick();
        for (var pending : List.copyOf(pendingDetachedCleanups.values())) {
            var settled = pending.cleanup.drain();
            deferred.add(settled.thenRun(() -> recordJournalFailure(pending, shutdownTick)));
            pendingDetachedCleanups.remove(pending.cleanup.matchId());
        }
        if (!deferred.isEmpty()) {
            if (detachedStorage != null) deferred.add(detachedStorage.settled());
            detachedStorage = new DetachedStorageDrain("detached match storage",
                CompletableFuture.allOf(deferred.toArray(CompletableFuture[]::new)));
        }
        if (failure != null) throw failure;
        if (ports.runtime().session() != null || pendingFailedStartCleanup != null || ports.runtime().pending())
            return DrainOutcome.retained("match and editor storage", "Match world release remains pending");
        if (!editorSettled)
            return DrainOutcome.retained("match and editor storage", "Editor or preview work remains pending");
        return DrainOutcome.settled("match and editor storage");
    }

    private boolean settleStartupForShutdown() {
        if (!ports.runtime().pending()) return true;
        ports.runtime().cancelPending();
        ports.runtime().advancePending(ports.runtime().tick());
        return !ports.runtime().pending();
    }

    private boolean prepareReleaseForShutdown(PendingRelease pending, ShutdownDeadline deadline) {
        if (pending.stage != MatchShutdownStage.TERMINAL_PREPARATION || pending.session == null) return true;
        if (!deadline.expired()) return pending.session.prepareRelease(ports.runtime().tick(), () -> !deadline.expired());

        int[] probes = {96};
        return pending.session.prepareRelease(ports.runtime().tick(), () -> probes[0]-- > 0);
    }

    private static BooleanSupplier shutdownParticipantAllowance(ShutdownDeadline deadline) {
        if (!deadline.expired()) return () -> !deadline.expired();
        var used = new java.util.concurrent.atomic.AtomicBoolean();
        return () -> !used.getAndSet(true);
    }

    void cleanupFailedStartOnShutdown(ShutdownDeadline deadline) {
        PendingFailedStartCleanup pending = pendingFailedStartCleanup;
        if (pending == null) return;
        do {
            if (!prepareReleaseForShutdown(pending.release, deadline)) return;
            var before = pending.release.stage;
            var attempt = attemptFailedStartCleanup(pending, shutdownParticipantAllowance(deadline), true);
            if (attempt.failure() != null) throw attempt.failure();
            if (attempt.complete()) {
                pendingFailedStartCleanup = null;
                return;
            }
            if (deadline.expired()) return;
            if (before != pending.release.stage) continue;
            if (pending.preparationFinished != null && !pending.preparationFinished.isDone()) {
                if (!ports.runtime().await(pending.preparationFinished, deadline)) return;
            } else if (before == MatchShutdownStage.COMPLETE && pending.creation != null) {
                if (!ports.runtime().await(pending.creation.settled(), deadline)) return;
            } else if (!awaitReleaseProgress(pending.release, deadline)) return;
        } while (!deadline.expired());
    }

    private boolean awaitReleaseProgress(PendingRelease pending, ShutdownDeadline deadline) {
        if (pending.stage == MatchShutdownStage.SESSION_RELEASE && pending.session != null
                && pending.session.host() instanceof MinecraftMatchHost host) {
            return host.releaseProgress().map(completion -> ports.runtime().await(completion, deadline)).orElse(false);
        }
        if (pending.stage == MatchShutdownStage.PORTAL_RELEASE && pending.session != null
                && pending.session.host() instanceof MinecraftMatchHost host) {
            return ports.runtime().await(host.retireCartography(), deadline);
        }
        if (pending.stage != MatchShutdownStage.WORLD_RELEASE) return false;
        java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
        return !deadline.expired();
    }

    static RuntimeException appendFailure(RuntimeException current, RuntimeException next) {
        if (next == null) return current;
        if (current == null) return next;
        current.addSuppressed(next);
        return current;
    }
}

package net.methanium.veiled.server;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.server.match.*;

import java.util.List;
import java.util.Map;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.DetachedMatchCleanup;
import net.methanium.veiled.game.session.state.ShutdownProgress;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.map.runtime.RuntimeMap;

import net.methanium.veiled.server.GameManager.FailedStartCleanupStatus;
import net.methanium.veiled.server.GameManager.AncillaryCleanupStatus;

public final class MatchShutdownCoordinator {
    private final GameManager manager;
    PendingFailedStartCleanup pendingFailedStartCleanup;
    final Map<MatchId, PendingDetachedCleanup> pendingDetachedCleanups = new java.util.LinkedHashMap<>();
    int finishRetryFailures;
    long finishRetryNotBeforeTick;
    private boolean waitingPublicationPending;
    private PendingTermination pendingTermination;
    ShutdownFaultInjector faultInjector = stage -> {};

    @FunctionalInterface
    interface ShutdownFaultInjector { void before(MatchShutdownStage stage); }

    private static final class PendingTermination {
        final GameSession session;
        MatchShutdownStage stage = MatchShutdownStage.SESSION_RELEASE;
        DetachedMatchCleanup detachedCleanup;
        String lastFailure;

        PendingTermination(GameSession session) { this.session = session; }
    }

    void requestTermination(GameSession session) {
        manager.releasePause(session);
        if (manager.session() != session) return;
        if (pendingTermination != null && pendingTermination.session != session)
            throw new IllegalStateException("Another match already owns termination state");
        if (pendingTermination == null) pendingTermination = new PendingTermination(session);
        if (session.finished()) manager.recaps().completeLivePresentation(session);
        session.matchEnd().admitTermination();
        manager.matchRuntime.active().runtime().acoustics().retireRouting();
        manager.waitingVoice.refresh();
    }

    boolean terminationRequested(GameSession session) {
        return pendingTermination != null && pendingTermination.session.matchId().equals(session.matchId());
    }

    void requireNoTermination() {
        if (pendingTermination != null) throw new IllegalStateException("Match termination remains pending");
    }

    void tickTermination(long tick) {
        var active = manager.session();
        if (active != null && active.phase() == net.methanium.veiled.game.session.state.MatchPhase.GAME_END
                && !active.finished() && !terminationRequested(active)) {
            active.tick(tick);
        }
        if (active != null && (active.finished() || terminationRequested(active))) tryFinishAutomatically(active, tick);
        retryWaitingPublication();
    }

    public java.util.Optional<MatchTerminationStatus> terminationStatus() {
        if (pendingTermination == null) return java.util.Optional.empty();
        return java.util.Optional.of(new MatchTerminationStatus(pendingTermination.session.matchId(),
            pendingTermination.stage, finishRetryFailures,
            Math.max(0, finishRetryNotBeforeTick - manager.server.getTickCount()), pendingTermination.lastFailure));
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
        private final MatchId matchId;
        private final GameSession session;
        private final RuntimeMap runtimeMap;
        private final net.methanium.veiled.server.lifecycle.ActiveMatch activated;
        private final long queuedAtTick;
        private int failures;
        private long nextAttemptTick;
        private long lastLogTick;
        private String lastFailure;

        private PendingFailedStartCleanup(MatchId matchId, GameSession session, RuntimeMap runtimeMap,
                long queuedAtTick, net.methanium.veiled.server.lifecycle.ActiveMatch activated) {
            this.matchId = matchId;
            this.session = session;
            this.runtimeMap = runtimeMap;
            this.activated = activated;
            this.queuedAtTick = queuedAtTick;
            this.nextAttemptTick = queuedAtTick + RetryPolicy.FAILED_START_INITIAL_TICKS;
        }
    }
    record FailedStartCleanupAttempt(boolean complete, RuntimeException failure) {}

    MatchShutdownCoordinator(GameManager manager) { this.manager = manager; }

    RuntimeException cleanupFailedStart(MatchId matchId, GameSession session, RuntimeMap runtime, long tick,
            net.methanium.veiled.server.lifecycle.ActiveMatch activated) {
        if (runtime == null) return null;
        PendingFailedStartCleanup pending = new PendingFailedStartCleanup(matchId, session, runtime, tick, activated);
        pendingFailedStartCleanup = pending;
        FailedStartCleanupAttempt attempt = attemptFailedStartCleanup(pending);
        if (attempt.complete()) pendingFailedStartCleanup = null;
        if (!attempt.complete()) {
            pending.failures = 1;
            pending.nextAttemptTick = tick + RetryPolicy.failedStartDelay(pending.failures);
            pending.lastFailure = summarizeFailure(attempt.failure());
            pending.lastLogTick = tick;
            pendingFailedStartCleanup = pending;
            net.methanium.veiled.Veiled.LOGGER.error(
                "Match {} failed to start; runtime {} remains owned by the failed-start cleanup queue",
                matchId, runtime.runtimeId(), attempt.failure());
        }
        return attempt.failure();
    }

    public void finishSession(GameSession finished) {
        net.methanium.veiled.server.lifecycle.ActiveMatch active = manager.matchRuntime.active();
        if (active == null || active.session() != finished) return;
        requestTermination(finished);
        PendingTermination pending = pendingTermination;
        try {
            while (pending.stage != MatchShutdownStage.COMPLETE) {
                faultInjector.before(pending.stage);
                switch (pending.stage) {
                    case SESSION_RELEASE -> {
                        manager.recaps().capture(finished, true);
                        ShutdownProgress progress = finished.attemptShutdown();
                        if (!progress.worldReleaseReady()) {
                            RuntimeException failure = progress.worldFailure();
                            if (failure == null) failure = new IllegalStateException("Match is not ready for world release");
                            if (progress.ancillaryFailure() != null) failure.addSuppressed(progress.ancillaryFailure());
                            throw failure;
                        }
                        pending.detachedCleanup = finished.detachedShutdownCleanup();
                        pending.stage = MatchShutdownStage.OBSERVER_EVACUATION;
                    }
                    case OBSERVER_EVACUATION -> {
                        manager.observerCoordinator.evacuateMatch(finished.matchId());
                        pending.stage = MatchShutdownStage.PORTAL_RELEASE;
                    }
                    case PORTAL_RELEASE -> {
                        if (active.portalStates() != null) active.portalStates().release();
                        if (active.portalAccess() != null) active.portalAccess().release();
                        pending.stage = MatchShutdownStage.LOCATOR_RESTORE;
                    }
                    case LOCATOR_RESTORE -> {
                        manager.locatorPolicy.restore(active.runtimeMap().level());
                        pending.stage = MatchShutdownStage.WORLD_RELEASE;
                    }
                    case WORLD_RELEASE -> {
                        manager.worldHost.release(active.runtimeMap());
                        pending.stage = MatchShutdownStage.LOBBY_PUBLICATION;
                    }
                    case LOBBY_PUBLICATION -> {
                        // Retain the session until detached cleanup has an owner.
                        queueOrCompleteDetachedCleanup(pending.detachedCleanup, manager.server.getTickCount());
                        manager.configuration.captureMatchReference(finished);
                        manager.lifecycle().recordEndedMatch(finished.matchId().value());
                        manager.matchRuntime.retire(manager.matchRuntime.retirementReceipt(active));
                        waitingPublicationPending = true;
                        pending.stage = MatchShutdownStage.COMPLETE;
                        pendingTermination = null;
                        publishWaitingState();
                        manager.runtimeDiagnostics().verifyWaitingOwnership("match-finished");
                    }
                    case COMPLETE -> { }
                }
            }
        } catch (RuntimeException failure) {
            pending.lastFailure = summarizeFailure(failure);
            net.methanium.veiled.Veiled.LOGGER.error("Match {} shutdown failed at stage {}",
                finished.matchId(), pending.stage, failure);
            throw failure;
        }
    }

    private void publishWaitingState() {
        manager.tabs.publish(true);
        manager.configuration.publishBookReference();
        manager.configuration.publishLobbyPresence();
        manager.connections.resetHands();
        manager.lifecycle().publish(net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING,
            manager.lifecycle().matchId());
        waitingPublicationPending = false;
    }

    void retryWaitingPublication() {
        if (!waitingPublicationPending) return;
        if (pendingFailedStartCleanup != null) return;
        if (manager.session() != null || manager.matchRuntime.pending() != null) {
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
        if (cleanup.complete()) return;
        PendingDetachedCleanup pending = new PendingDetachedCleanup(cleanup, tick);
        pendingDetachedCleanups.put(cleanup.matchId(), pending);
        cleanup.start();
    }

    FailedStartCleanupAttempt attemptFailedStartCleanup(PendingFailedStartCleanup pending) {
        RuntimeException failure = null;
        try {
            if (pending.session != null) {
                ShutdownProgress shutdown = pending.session.attemptShutdown();
                failure = appendFailure(failure, shutdown.worldFailure());
                if (!shutdown.worldReleaseReady()) {
                    failure = appendFailure(failure, shutdown.ancillaryFailure());
                    if (failure == null) failure = new IllegalStateException(
                        "Failed-start session is not ready for world release");
                    return new FailedStartCleanupAttempt(false, failure);
                }
            }
            DetachedMatchCleanup detached = pending.session == null ? null : pending.session.detachedShutdownCleanup();
            manager.observerCoordinator.evacuateMatch(pending.matchId);
            if (pending.activated != null) {
                if (pending.activated.portalStates() != null) pending.activated.portalStates().release();
                if (pending.activated.portalAccess() != null) pending.activated.portalAccess().release();
            }
            manager.locatorPolicy.restore(pending.runtimeMap.level());
            manager.worldHost.release(pending.runtimeMap);
            if (detached != null) queueOrCompleteDetachedCleanup(detached, manager.server.getTickCount());
            return new FailedStartCleanupAttempt(true, failure);
        } catch (RuntimeException exception) {
            return new FailedStartCleanupAttempt(false, appendFailure(failure, exception));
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
                pending.matchId, pending.runtimeMap.runtimeId(), pending.failures);
            if (attempt.failure() != null) net.methanium.veiled.Veiled.LOGGER.warn(
                "Failed-start runtime {} was released, but ancillary cleanup remains pending",
                pending.runtimeMap.runtimeId(), attempt.failure());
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
                pending.matchId, pending.runtimeMap.runtimeId(), pending.failures, delay, attempt.failure());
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
            if (!retry.cleanup.inFlight()) {
                if (tick >= retry.nextAttemptTick) retry.cleanup.start();
                continue;
            }
            if (!retry.cleanup.ready()) continue;
            RuntimeException failure = retry.cleanup.poll();
            if (retry.cleanup.complete()) {
                iterator.remove();
                net.methanium.veiled.Veiled.LOGGER.info(
                    "Completed deferred shutdown cleanup for match {} after {} failed attempt(s) and {} ticks",
                    retry.cleanup.matchId(), retry.failures, tick - retry.queuedAtTick);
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
            finishSession(active);
            finishRetryFailures = 0;
            finishRetryNotBeforeTick = 0;
        } catch (RuntimeException failure) {
            if (manager.matchRuntime.active() == null || manager.matchRuntime.active().session() != active) {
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
        long now = manager.server.getTickCount();
        return java.util.Optional.of(new FailedStartCleanupStatus(pending.matchId,
            pending.runtimeMap.runtimeId(), pending.failures, Math.max(0L, now - pending.queuedAtTick),
            Math.max(0L, pending.nextAttemptTick - now), pending.lastFailure));
    }

    public List<AncillaryCleanupStatus> ancillaryCleanupStatuses() {
        long tick = manager.server.getTickCount();
        return pendingDetachedCleanups.values().stream().map(retry -> {
            return new AncillaryCleanupStatus(retry.cleanup.matchId(), retry.failures,
                Math.max(0L, tick - retry.queuedAtTick), Math.max(0L, retry.nextAttemptTick - tick),
                retry.cleanup.pendingSteps(), retry.lastFailure);
        }).toList();
    }

    public boolean hasPendingCleanup() {
        return pendingFailedStartCleanup != null || !pendingDetachedCleanups.isEmpty()
            || manager.editorWorlds.hasDeferredCleanup() || !manager.previews.deferredPreviewCleanup.isEmpty();
    }

    public int retryCleanupNow() {
        int attempted = 0;
        long tick = manager.server.getTickCount();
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
            attempted += manager.editorWorlds.retryDeferredCleanup();
        } catch (RuntimeException exception) {
            net.methanium.veiled.Veiled.LOGGER.error("Manual deferred map-world cleanup failed", exception);
        }
        try {
            attempted += manager.previews.retryDeferredPreviews();
        } catch (RuntimeException exception) {
            net.methanium.veiled.Veiled.LOGGER.error("Manual deferred preview cleanup failed", exception);
        }
        return attempted;
    }

    public boolean terminateFailedResolution() {
        GameSession active = manager.session();
        if (active == null || active.resolution().status()
                != net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED) return false;
        active.audit("admin_terminate_failed_resolution", active.resolution().failure());
        return stopGame();
    }

    public boolean stopGame() {
        if (manager.matchRuntime.pending() != null) {
            manager.matchRuntime.requestCancellation();
            return true;
        }
        GameSession active = manager.session();
        if (active == null) return false;
        requestTermination(active);
        tryFinishAutomatically(active, manager.server.getTickCount());
        return true;
    }

    public int pendingDetachedCleanupCount() { return pendingDetachedCleanups.size(); }
    public boolean waitingPublicationPending() { return waitingPublicationPending; }

    void shutdown() {
        RuntimeException failure = null;
        try {
            stopGame();
            if (manager.session() != null) finishSession(manager.session());
            if (manager.matchRuntime.pending() != null) {
                manager.startup.finishPendingMatchStart(manager.server.getTickCount());
            }
        } catch (RuntimeException exception) {
            failure = exception;
        }
        try {
            cleanupFailedStartOnShutdown();
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        try {
            manager.editorWorlds.shutdown();
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        try {
            manager.previews.clearMapPreviews();
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        try {
            manager.previews.retryDeferredPreviews();
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        for (var pending : List.copyOf(pendingDetachedCleanups.values())) {
            var completion = pending.cleanup.start();
            manager.server.managedBlock(completion::isDone);
            var artifactFailure = pending.cleanup.poll();
            if (pending.cleanup.complete()) pendingDetachedCleanups.remove(pending.cleanup.matchId());
            else {
                net.methanium.veiled.Veiled.LOGGER.error("Shutdown retained incomplete artifacts for match {}: {}",
                    pending.cleanup.matchId(), pending.cleanup.pendingSteps(), artifactFailure);
                failure = appendFailure(failure, artifactFailure == null
                    ? new IllegalStateException("Detached artifacts remain pending") : artifactFailure);
            }
        }
        if (failure != null) throw failure;
    }

    void cleanupFailedStartOnShutdown() {
        PendingFailedStartCleanup pending = pendingFailedStartCleanup;
        if (pending == null) return;
        FailedStartCleanupAttempt attempt = attemptFailedStartCleanup(pending);
        if (attempt.complete()) {
            pendingFailedStartCleanup = null;
            return;
        }
        RuntimeException failure = attempt.failure();
        if (failure == null) failure = new IllegalStateException("Failed-start runtime "
            + pending.runtimeMap.runtimeId() + " could not be released during shutdown");
        throw failure;
    }

    static RuntimeException appendFailure(RuntimeException current, RuntimeException next) {
        if (next == null) return current;
        if (current == null) return next;
        current.addSuppressed(next);
        return current;
    }
}

package net.methanium.veiled.server;

import java.util.List;
import java.util.Map;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.DetachedMatchCleanup;
import net.methanium.veiled.game.ShutdownProgress;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.map.RuntimeMap;

import net.methanium.veiled.server.GameManager.FailedStartCleanupStatus;
import net.methanium.veiled.server.GameManager.AncillaryCleanupStatus;

final class MatchShutdownCoordinator {
    private final GameManager manager;
    PendingFailedStartCleanup pendingFailedStartCleanup;
    final Map<MatchId, PendingDetachedCleanup> pendingDetachedCleanups = new java.util.LinkedHashMap<>();
    int finishRetryFailures;
    long finishRetryNotBeforeTick;
    private boolean waitingPublicationPending;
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
        private final long queuedAtTick;
        private int failures;
        private long nextAttemptTick;
        private long lastLogTick;
        private String lastFailure;

        private PendingFailedStartCleanup(MatchId matchId, GameSession session, RuntimeMap runtimeMap,
                long queuedAtTick) {
            this.matchId = matchId;
            this.session = session;
            this.runtimeMap = runtimeMap;
            this.queuedAtTick = queuedAtTick;
            this.nextAttemptTick = queuedAtTick + RetryPolicy.FAILED_START_INITIAL_TICKS;
        }
    }
    record FailedStartCleanupAttempt(boolean complete, RuntimeException failure) {}

    MatchShutdownCoordinator(GameManager manager) { this.manager = manager; }

    RuntimeException cleanupFailedStart(MatchId matchId, GameSession session, RuntimeMap runtime, long tick) {
        if (runtime == null) return null;
        PendingFailedStartCleanup pending = new PendingFailedStartCleanup(matchId, session, runtime, tick);
        FailedStartCleanupAttempt attempt = attemptFailedStartCleanup(pending);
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

    void finishSession(GameSession finished) {
        MatchStartupCoordinator.ActiveMatch active = manager.startup.activeMatch;
        if (active == null || active.session() != finished) return;
        MatchShutdownStage stage = MatchShutdownStage.SESSION_RELEASE;
        try {
        ShutdownProgress progress = finished.attemptShutdown();
        if (!progress.worldReleaseReady()) {
            RuntimeException failure = progress.worldFailure();
            if (failure == null) failure = new IllegalStateException("Match is not ready for world release");
            if (progress.ancillaryFailure() != null) failure.addSuppressed(progress.ancillaryFailure());
            throw failure;
        }
        DetachedMatchCleanup detached = finished.detachedShutdownCleanup();
        stage = MatchShutdownStage.OBSERVER_EVACUATION;
        manager.observerCoordinator.evacuateMatch(finished.matchId());
        stage = MatchShutdownStage.PORTAL_RELEASE;
        if (active.portalStates() != null) active.portalStates().release();
        if (active.portalAccess() != null) active.portalAccess().release();
        stage = MatchShutdownStage.LOCATOR_RESTORE;
        manager.locatorPolicy.restore(active.runtimeMap().level());
        stage = MatchShutdownStage.WORLD_RELEASE;
        manager.worldHost.release(active.runtimeMap());
        manager.startup.activeMatch = null;
        waitingPublicationPending = true;
        stage = MatchShutdownStage.LOBBY_PUBLICATION;
        publishWaitingState();
        stage = MatchShutdownStage.COMPLETE;
        queueOrCompleteDetachedCleanup(detached, manager.server.getTickCount());
        manager.verifyWaitingOwnership("match-finished");
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Match {} shutdown failed at stage {}",
                finished.matchId(), stage, failure);
            throw failure;
        }
    }

    private void publishWaitingState() {
        manager.tabs.publish(true);
        manager.configuration.publishBookReference();
        manager.configuration.publishLobbyPresence();
        manager.connections.resetHands();
        manager.publishLifecycle(net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING,
            manager.lifecycleMatchId());
        waitingPublicationPending = false;
    }

    void retryWaitingPublication() {
        if (!waitingPublicationPending) return;
        try {
            publishWaitingState();
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Waiting-state publication remains pending", failure);
        }
    }

    private void queueOrCompleteDetachedCleanup(DetachedMatchCleanup cleanup, long tick) {
        RuntimeException failure = cleanup.attempt();
        if (cleanup.complete()) return;
        PendingDetachedCleanup pending = new PendingDetachedCleanup(cleanup, tick);
        pending.failures = 1;
        pending.lastFailure = summarizeFailure(failure);
        pending.nextAttemptTick = tick + RetryPolicy.ancillaryDelay(pending.failures);
        pending.lastLogTick = tick;
        pendingDetachedCleanups.put(cleanup.matchId(), pending);
        net.methanium.veiled.Veiled.LOGGER.error(
            "Match {} runtime was released, but detached artifact cleanup remains pending: {}",
            cleanup.matchId(), cleanup.pendingSteps(), failure);
    }

    FailedStartCleanupAttempt attemptFailedStartCleanup(PendingFailedStartCleanup pending) {
        RuntimeException failure = null;
        ShutdownProgress shutdown = null;
        if (pending.session != null) {
            shutdown = pending.session.attemptShutdown();
            failure = appendFailure(failure, shutdown.worldFailure());
            if (!shutdown.worldReleaseReady()) {
                failure = appendFailure(failure, shutdown.ancillaryFailure());
                if (failure == null) failure = new IllegalStateException(
                    "Failed-start session is not ready for world release");
                return new FailedStartCleanupAttempt(false, failure);
            }
        }
        DetachedMatchCleanup detached = pending.session == null ? null : pending.session.detachedShutdownCleanup();
        try {
            manager.observerCoordinator.evacuateMatch(pending.matchId);
            manager.locatorPolicy.restore(pending.runtimeMap.level());
            manager.worldHost.release(pending.runtimeMap);
        } catch (RuntimeException exception) {
            return new FailedStartCleanupAttempt(false, appendFailure(failure, exception));
        }
        if (detached != null) queueOrCompleteDetachedCleanup(detached, manager.server.getTickCount());
        return new FailedStartCleanupAttempt(true, failure);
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

    static String summarizeFailure(Throwable failure) {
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
            if (tick < retry.nextAttemptTick) continue;
            RuntimeException failure = retry.cleanup.attempt();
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
            if (manager.startup.activeMatch == null || manager.startup.activeMatch.session() != active) {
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

    java.util.Optional<FailedStartCleanupStatus> failedStartCleanupStatus() {
        PendingFailedStartCleanup pending = pendingFailedStartCleanup;
        if (pending == null) return java.util.Optional.empty();
        long now = manager.server.getTickCount();
        return java.util.Optional.of(new FailedStartCleanupStatus(pending.matchId,
            pending.runtimeMap.runtimeId(), pending.failures, Math.max(0L, now - pending.queuedAtTick),
            Math.max(0L, pending.nextAttemptTick - now), pending.lastFailure));
    }

    List<AncillaryCleanupStatus> ancillaryCleanupStatuses() {
        long tick = manager.server.getTickCount();
        return pendingDetachedCleanups.values().stream().map(retry -> {
            return new AncillaryCleanupStatus(retry.cleanup.matchId(), retry.failures,
                Math.max(0L, tick - retry.queuedAtTick), Math.max(0L, retry.nextAttemptTick - tick),
                retry.cleanup.pendingSteps(), retry.lastFailure);
        }).toList();
    }

    boolean hasPendingCleanup() {
        return pendingFailedStartCleanup != null || !pendingDetachedCleanups.isEmpty()
            || manager.editorWorlds.hasDeferredCleanup() || !manager.previews.deferredPreviewCleanup.isEmpty();
    }

    int retryCleanupNow() {
        int attempted = 0;
        long tick = manager.server.getTickCount();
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

    boolean stopGame() {
        if (manager.startup.pendingMatchStart != null) {
            manager.startup.cancelPendingMatchStart = true;
            return true;
        }
        GameSession active = manager.session();
        if (active == null) return false;
        finishSession(active);
        return true;
    }

    int pendingDetachedCleanupCount() { return pendingDetachedCleanups.size(); }

    void shutdown() {
        RuntimeException failure = null;
        try {
            stopGame();
            if (manager.startup.pendingMatchStart != null) {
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
            if (failure == null) failure = exception;
            else failure.addSuppressed(exception);
        }
        try {
            manager.previews.clearMapPreviews();
        } catch (RuntimeException exception) {
            if (failure == null) failure = exception;
            else failure.addSuppressed(exception);
        }
        try {
            manager.previews.cleanupDeferredPreviewsOnShutdown();
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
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

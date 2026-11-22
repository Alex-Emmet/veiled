package net.methanium.veiled.server;

import net.methanium.veiled.server.lifecycle.DrainOutcome;

import net.methanium.veiled.server.lifecycle.ShutdownDeadline;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.lifecycle.ActiveMatch;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.server.match.*;

import java.util.List;
import java.util.Map;

import net.methanium.veiled.game.session.state.DetachedMatchCleanup;
import net.methanium.veiled.game.session.state.ShutdownProgress;

import net.methanium.veiled.server.GameManager.FailedStartCleanupStatus;
import net.methanium.veiled.server.GameManager.AncillaryCleanupStatus;

public final class MatchShutdownCoordinator {
    private MatchShutdownPorts.Ports ports;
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
        ports.presentation().releasePause(session);
        if (ports.runtime().session() != session) return;
        if (pendingTermination != null && pendingTermination.session != session)
            throw new IllegalStateException("Another match already owns termination state");
        if (pendingTermination == null) pendingTermination = new PendingTermination(session);
        if (session.finished()) ports.presentation().completeLive(session);
        session.matchEnd().admitTermination();
        ports.runtime().active().runtime().acoustics().retireRouting();
        ports.presentation().refreshVoice();
    }

    boolean terminationRequested(GameSession session) {
        return pendingTermination != null && pendingTermination.session.matchId().equals(session.matchId());
    }

    void requireNoTermination() {
        if (pendingTermination != null) throw new IllegalStateException("Match termination remains pending");
    }

    void tickTermination(long tick) {
        var active = ports.runtime().session();
        if (active != null && (active.finished() || terminationRequested(active))) tryFinishAutomatically(active, tick);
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

    MatchShutdownCoordinator() {}
    void bind(MatchShutdownPorts.Ports ports) {
        if (this.ports != null) throw new IllegalStateException("Shutdown inputs already bound");
        this.ports = java.util.Objects.requireNonNull(ports);
    }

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
        net.methanium.veiled.server.lifecycle.ActiveMatch active = ports.runtime().active();
        if (active == null || active.session() != finished) return;
        requestTermination(finished);
        PendingTermination pending = pendingTermination;
        try {
            while (pending.stage != MatchShutdownStage.COMPLETE) {
                faultInjector.before(pending.stage);
                switch (pending.stage) {
                    case SESSION_RELEASE -> {
                        ports.presentation().capture(finished);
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
                        ports.worlds().evacuate(finished.matchId());
                        pending.stage = MatchShutdownStage.PORTAL_RELEASE;
                    }
                    case PORTAL_RELEASE -> {
                        if (active.portalStates() != null) active.portalStates().release();
                        if (active.portalAccess() != null) active.portalAccess().release();
                        pending.stage = MatchShutdownStage.LOCATOR_RESTORE;
                    }
                    case LOCATOR_RESTORE -> {
                        ports.worlds().restoreLocator(active.runtimeMap());
                        pending.stage = MatchShutdownStage.WORLD_RELEASE;
                    }
                    case WORLD_RELEASE -> {
                        ports.worlds().release(active.runtimeMap());
                        pending.stage = MatchShutdownStage.LOBBY_PUBLICATION;
                    }
                    case LOBBY_PUBLICATION -> {
                        // Retain the session until detached cleanup has an owner.
                        queueOrCompleteDetachedCleanup(pending.detachedCleanup, ports.runtime().tick());
                        ports.presentation().captureReference(finished);
                        ports.presentation().recordEnded(finished.matchId().value());
                        ports.runtime().retire(active);
                        waitingPublicationPending = true;
                        pending.stage = MatchShutdownStage.COMPLETE;
                        pendingTermination = null;
                        publishWaitingState();
                        ports.presentation().verifyWaiting();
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
            ports.worlds().evacuate(pending.matchId);
            if (pending.activated != null) {
                if (pending.activated.portalStates() != null) pending.activated.portalStates().release();
                if (pending.activated.portalAccess() != null) pending.activated.portalAccess().release();
            }
            ports.worlds().restoreLocator(pending.runtimeMap);
            ports.worlds().release(pending.runtimeMap);
            if (detached != null) queueOrCompleteDetachedCleanup(detached, ports.runtime().tick());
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
        return java.util.Optional.of(new FailedStartCleanupStatus(pending.matchId,
            pending.runtimeMap.runtimeId(), pending.failures, Math.max(0L, now - pending.queuedAtTick),
            Math.max(0L, pending.nextAttemptTick - now), pending.lastFailure));
    }

    public List<AncillaryCleanupStatus> ancillaryCleanupStatuses() {
        long tick = ports.runtime().tick();
        return pendingDetachedCleanups.values().stream().map(retry -> {
            return new AncillaryCleanupStatus(retry.cleanup.matchId(), retry.failures,
                Math.max(0L, tick - retry.queuedAtTick), Math.max(0L, retry.nextAttemptTick - tick),
                retry.cleanup.pendingSteps(), retry.lastFailure);
        }).toList();
    }

    public boolean hasPendingCleanup() {
        return pendingFailedStartCleanup != null || !pendingDetachedCleanups.isEmpty()
            || ports.worlds().cleanupPending();
    }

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

    DrainOutcome shutdown(ShutdownDeadline deadline) {
        RuntimeException failure = null;
        boolean editorSettled = false;
        try {
            stopGame();
            if (ports.runtime().session() != null) finishSession(ports.runtime().session());
            if (ports.runtime().pending()) {
                ports.runtime().advancePending(ports.runtime().tick());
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
            editorSettled = ports.worlds().shutdownEditors(deadline);
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        try {
            ports.worlds().clearPreviews();
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        try {
            ports.worlds().retryPreviews();
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        boolean detachedSettled = true;
        for (var pending : List.copyOf(pendingDetachedCleanups.values())) {
            var completion = pending.cleanup.start();
            if (!ports.runtime().await(completion, deadline)) {
                detachedSettled = false;
                continue;
            }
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
        if (!editorSettled || !detachedSettled) {
            return DrainOutcome.retained("match and editor storage",
                !editorSettled ? "Editor opening or checkpoints remain pending" : "Detached match writes remain pending");
        }
        return DrainOutcome.settled("match and editor storage");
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

final class MatchShutdownPorts {
    interface Runtime {
        GameSession session();
        ActiveMatch active();
        boolean pending();
        void cancelPending();
        void advancePending(long tick);
        void retire(ActiveMatch active);
        long tick();
        boolean await(CompletableFuture<?> completion, ShutdownDeadline deadline);
    }
    interface Worlds {
        void evacuate(MatchId match);
        void restoreLocator(RuntimeMap runtime);
        void release(RuntimeMap runtime);
        boolean cleanupPending();
        int retryEditors();
        int retryPreviews();
        boolean shutdownEditors(ShutdownDeadline deadline);
        void clearPreviews();
    }
    interface Presentation {
        void releasePause(GameSession session);
        void completeLive(GameSession session);
        void capture(GameSession session);
        void refreshVoice();
        void captureReference(GameSession session);
        void recordEnded(UUID match);
        void publishWaiting();
        void verifyWaiting();
    }
    record Ports(Runtime runtime, Worlds worlds, Presentation presentation) {}
    private MatchShutdownPorts() {}
    static Ports assemble(net.methanium.veiled.server.lifecycle.MatchRuntimeOwner runtime,
            net.minecraft.server.MinecraftServer server, MatchStartupCoordinator startup,
            net.methanium.veiled.server.observer.ObserverCoordinator observers,
            net.methanium.veiled.server.match.MatchLocatorPolicy locator,
            net.methanium.veiled.infrastructure.world.api.MatchWorlds worlds,
            net.methanium.veiled.map.runtime.MapEditorWorldController editor, MapPreviewCoordinator previews,
            net.methanium.veiled.server.recap.ServerRecapDelivery recaps, WaitingVoiceService voice,
            WaitingConfigurationCoordinator configuration,
            net.methanium.veiled.server.presentation.MatchClientLifecyclePublisher lifecycle,
            PlayerTabPresentationService tabs,
            PlayerConnectionCoordinator connections, net.methanium.veiled.server.runtime.RuntimeDiagnostics diagnostics,
            net.methanium.veiled.server.match.MatchAdministrationServices administration) {
        return new Ports(new Runtime() {
            public GameSession session() { return runtime.active() == null ? null : runtime.active().session(); }
            public ActiveMatch active() { return runtime.active(); }
            public boolean pending() { return runtime.pending() != null; }
            public void cancelPending() { runtime.requestCancellation(); }
            public void advancePending(long tick) { startup.finishPendingMatchStart(tick); }
            public void retire(ActiveMatch active) { runtime.retire(runtime.retirementReceipt(active)); }
            public long tick() { return server.getTickCount(); }
            public boolean await(CompletableFuture<?> completion, ShutdownDeadline deadline) {
                return deadline.await(server, completion::isDone);
            }
        }, new Worlds() {
            public void evacuate(MatchId match) { observers.evacuateMatch(match); }
            public void restoreLocator(RuntimeMap runtime) { locator.restore(runtime.level()); }
            public void release(RuntimeMap runtime) { worlds.release(runtime); }
            public boolean cleanupPending() { return editor.hasDeferredCleanup() || !previews.deferredPreviewCleanup.isEmpty(); }
            public int retryEditors() { return editor.retryDeferredCleanup(); }
            public int retryPreviews() { return previews.retryDeferredPreviews(); }
            public boolean shutdownEditors(ShutdownDeadline deadline) { return editor.shutdown(deadline); }
            public void clearPreviews() { previews.clearMapPreviews(); }
        }, new Presentation() {
            public void releasePause(GameSession session) {
                if (runtime.active() == null || runtime.active().session() != session) return;
                session.leavePauseForGameEnd();
                administration.clearPauseGuard();
            }
            public void completeLive(GameSession session) { recaps.completeLivePresentation(session); }
            public void capture(GameSession session) { recaps.capture(session, true); }
            public void refreshVoice() { voice.refresh(); }
            public void captureReference(GameSession session) { configuration.captureMatchReference(session); }
            public void recordEnded(UUID match) { lifecycle.recordEndedMatch(match); }
            public void publishWaiting() {
                tabs.publish(true);
                configuration.publishBookReference();
                configuration.publishLobbyPresence();
                connections.resetHands();
                lifecycle.publish(net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING,
                    lifecycle.matchId());
            }
            public void verifyWaiting() { diagnostics.verifyWaitingOwnership("match-finished"); }
        });
    }
}

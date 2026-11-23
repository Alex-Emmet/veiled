package net.methanium.veiled.server;

import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

import net.methanium.veiled.server.lifecycle.ShutdownDeadline;

import java.util.UUID;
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

import net.methanium.veiled.server.GameManager.FailedStartCleanupStatus;
import net.methanium.veiled.server.GameManager.AncillaryCleanupStatus;

public final class MatchShutdownCoordinator {
    private MatchShutdownPorts.Ports ports;
    private final LongSupplier clock;
    PendingFailedStartCleanup pendingFailedStartCleanup;
    final Map<MatchId, PendingDetachedCleanup> pendingDetachedCleanups = new java.util.LinkedHashMap<>();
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
        MatchShutdownStage stage = MatchShutdownStage.SESSION_RELEASE;
        DetachedMatchCleanup detachedCleanup;
        String lastFailure;
        boolean archiveCaptured;
        boolean routingRetired;

        PendingRelease(MatchId matchId, GameSession session, RuntimeMap runtimeMap, ActiveMatch active) {
            this.matchId = matchId;
            this.session = session;
            this.runtimeMap = runtimeMap;
            this.active = active;
        }
    }

    void requestTermination(GameSession session) {
        if (ports.runtime().session() != session) return;
        if (pendingTermination != null && pendingTermination.session != session)
            throw new IllegalStateException("Another match already owns termination state");
        if (pendingTermination == null) {
            ports.presentation().releasePause(session);
            if (session.finished()) ports.presentation().completeLive(session);
            var active = ports.runtime().active();
            pendingTermination = new PendingRelease(session.matchId(), session, active.runtimeMap(), active);
            session.matchEnd().admitTermination();
        }
        if (!pendingTermination.routingRetired) {
            pendingTermination.active.runtime().acoustics().retireRouting();
            ports.presentation().refreshVoice();
            pendingTermination.routingRetired = true;
        }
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
        private final PendingRelease release;
        private final long queuedAtTick;
        private int failures;
        private long nextAttemptTick;
        private long lastLogTick;
        private String lastFailure;

        private PendingFailedStartCleanup(MatchId matchId, GameSession session, RuntimeMap runtimeMap,
                long queuedAtTick, ActiveMatch activated) {
            release = new PendingRelease(matchId, session, runtimeMap, activated);
            this.queuedAtTick = queuedAtTick;
            nextAttemptTick = queuedAtTick + RetryPolicy.FAILED_START_INITIAL_TICKS;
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
        if (runtime == null) return null;
        PendingFailedStartCleanup pending = new PendingFailedStartCleanup(matchId, session, runtime, tick, activated);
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
                matchId, runtime.runtimeId(), attempt.failure());
        }
        if (!attempt.complete() && attempt.failure() == null) pending.nextAttemptTick = tick + 1;
        return attempt.failure();
    }

    private void advanceSessionRelease(GameSession finished, BooleanSupplier mayStartParticipant) {
        if (ports.runtime().session() != finished) return;
        requestTermination(finished);
        var pending = pendingTermination;
        try {
            faultInjector.before(pending.stage);
            advanceRelease(pending, mayStartParticipant, true);
        } catch (RuntimeException failure) {
            pending.lastFailure = summarizeFailure(failure);
            net.methanium.veiled.Veiled.LOGGER.error("Match {} shutdown failed at stage {}",
                finished.matchId(), pending.stage, failure);
            throw failure;
        }
    }

    private void advanceRelease(PendingRelease pending, BooleanSupplier mayStartParticipant, boolean live) {
        switch (pending.stage) {
            case SESSION_RELEASE -> {
                var session = pending.session;
                if (session != null) {
                    if (live && !pending.archiveCaptured) {
                        ports.presentation().capture(session);
                        pending.archiveCaptured = true;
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
                if (active != null && active.portalStates() != null) active.portalStates().release();
                if (active != null && active.portalAccess() != null) active.portalAccess().release();
                pending.stage = MatchShutdownStage.LOCATOR_RESTORE;
            }
            case LOCATOR_RESTORE -> {
                ports.worlds().restoreLocator(pending.runtimeMap);
                pending.stage = MatchShutdownStage.WORLD_RELEASE;
            }
            case WORLD_RELEASE -> {
                if (ports.worlds().advanceRelease(pending.runtimeMap)) pending.stage = MatchShutdownStage.LOBBY_PUBLICATION;
            }
            case LOBBY_PUBLICATION -> {
                if (pending.detachedCleanup != null) queueOrCompleteDetachedCleanup(pending.detachedCleanup, ports.runtime().tick());
                if (live) {
                    ports.presentation().captureReference(pending.session);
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
        if (cleanup.complete()) return;
        PendingDetachedCleanup pending = new PendingDetachedCleanup(cleanup, tick);
        if (pendingDetachedCleanups.putIfAbsent(cleanup.matchId(), pending) == null) cleanup.start();
    }

    FailedStartCleanupAttempt attemptFailedStartCleanup(PendingFailedStartCleanup pending) {
        return attemptFailedStartCleanup(pending, participantAllowance());
    }

    private FailedStartCleanupAttempt attemptFailedStartCleanup(PendingFailedStartCleanup pending,
            BooleanSupplier mayStartParticipant) {
        try {
            advanceRelease(pending.release, mayStartParticipant, false);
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
                pending.release.matchId, pending.release.runtimeMap.runtimeId(), pending.failures);
            if (attempt.failure() != null) net.methanium.veiled.Veiled.LOGGER.warn(
                "Failed-start runtime {} was released, but ancillary cleanup remains pending",
                pending.release.runtimeMap.runtimeId(), attempt.failure());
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
                pending.release.matchId, pending.release.runtimeMap.runtimeId(), pending.failures, delay, attempt.failure());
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
            advanceSessionRelease(active, participantAllowance());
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
            pending.release.runtimeMap.runtimeId(), pending.failures, Math.max(0L, now - pending.queuedAtTick),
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
    DetachedStorageDrain detachedStorage() { return detachedStorage; }

    DrainOutcome shutdown(ShutdownDeadline deadline) {
        RuntimeException failure = null;
        boolean editorSettled = false;
        try {
            var active = ports.runtime().session();
            if (active != null) {
                requestTermination(active);
                while (!deadline.expired() && ports.runtime().session() == active) {
                    var before = pendingTermination.stage;
                    advanceSessionRelease(active, () -> !deadline.expired());
                    if (pendingTermination != null && before == pendingTermination.stage
                            && before != MatchShutdownStage.WORLD_RELEASE) break;
                }
            }
            if (ports.runtime().pending()) {
                ports.runtime().cancelPending();
                ports.runtime().advancePending(ports.runtime().tick());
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
            ports.worlds().clearPreviews();
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        try {
            ports.worlds().retryPreviews();
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        var deferred = new java.util.ArrayList<CompletableFuture<Void>>();
        for (var pending : List.copyOf(pendingDetachedCleanups.values())) {
            var completion = pending.cleanup.start();
            if (!ports.runtime().await(completion, deadline)) {
                deferred.add(completion.thenRun(() -> {
                    if (!pending.cleanup.complete())
                        throw new IllegalStateException("Detached artifacts remain pending for " + pending.cleanup.matchId(),
                            pending.cleanup.poll());
                }));
                pendingDetachedCleanups.remove(pending.cleanup.matchId());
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
        if (!deferred.isEmpty()) {
            if (detachedStorage != null) deferred.add(detachedStorage.settled());
            detachedStorage = new DetachedStorageDrain("detached match storage",
                CompletableFuture.allOf(deferred.toArray(CompletableFuture[]::new)));
        }
        if (failure != null) throw failure;
        if (ports.runtime().session() != null || pendingFailedStartCleanup != null || ports.runtime().pending())
            return DrainOutcome.retained("match and editor storage", "Match world release remains pending");
        if (!editorSettled)
            return DrainOutcome.retained("match and editor storage", "Editor opening or checkpoints remain pending");
        return DrainOutcome.settled("match and editor storage");
    }

    void cleanupFailedStartOnShutdown(ShutdownDeadline deadline) {
        PendingFailedStartCleanup pending = pendingFailedStartCleanup;
        if (pending == null) return;
        while (!deadline.expired()) {
            var before = pending.release.stage;
            var attempt = attemptFailedStartCleanup(pending, () -> !deadline.expired());
            if (attempt.failure() != null) throw attempt.failure();
            if (attempt.complete()) {
                pendingFailedStartCleanup = null;
                return;
            }
            if (before == pending.release.stage && before != MatchShutdownStage.WORLD_RELEASE) return;
        }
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
        boolean evacuate(MatchId match);
        void restoreLocator(RuntimeMap runtime);
        boolean advanceRelease(RuntimeMap runtime);
        PreparationLimits preparationLimits();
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
            public boolean evacuate(MatchId match) { return observers.evacuateMatch(match); }
            public void restoreLocator(RuntimeMap runtime) { locator.restore(runtime.level()); }
            public boolean advanceRelease(RuntimeMap runtime) { return worlds.advanceRelease(runtime); }
            public PreparationLimits preparationLimits() { return worlds.preparationLimits(); }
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

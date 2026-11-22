package net.methanium.veiled.server.lobby;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCapacityException;
import net.methanium.veiled.infrastructure.world.api.LobbyWorlds;
import net.methanium.veiled.infrastructure.world.preparation.OwnedSpatialPreparation;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.methanium.veiled.server.lobby.LobbyStatus.Lifecycle;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator.Diagnostic;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator.FailureReason;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator.Stability;
import net.methanium.veiled.server.lobby.bootstrap.InstalledLobby;
import net.methanium.veiled.server.spatial.VoiceContributionLease;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.minecraft.server.MinecraftServer;

final class LobbySceneController {
    private static final class Attempt {
        final SpatialContextId id = SpatialContextId.create();
        // The attempt closes the voice lease and source pin, including on failed preparation.
        VoiceContributionLease voice;
        AutoCloseable pin;
        RuntimeMap world;
        OwnedSpatialPreparation preparation;
        CompletableFuture<PreparedSpatialRuntime> result;
        CompletableFuture<Void> settled, workersFinished, artifactCleanup;
        PublicLobbyRuntime retiredRuntime;
        boolean ready;
        boolean cancellationRequested;
    }

    private final MinecraftServer server;
    private final LobbyWorlds worlds;
    private final InstalledLobby installed;
    private final PrimaryLobbyHostContract installedHost;
    private final LongSupplier clock;
    private final LobbyRuntimeRetry runtimeRetry = new LobbyRuntimeRetry();
    private final LobbyHealthTracker health;
    private final Runnable sceneRetired;

    private Attempt attempt;
    private PublicLobbyRuntime active;
    private Stability stability = Stability.NOT_OBSERVED;
    private long generation;
    private long retryAt;
    private Lifecycle lifecycle = Lifecycle.DISABLED;
    private boolean recoveryRequired;
    private boolean cleanupReported;
    private String failure;
    private Diagnostic operationalDiagnostic;

    LobbySceneController(MinecraftServer server, LobbyWorlds worlds, InstalledLobby installed,
            PrimaryLobbyHostContract installedHost, LongSupplier clock, long stabilityNanos, Runnable sceneRetired) {
        this.server = server;
        this.worlds = worlds;
        this.installed = installed;
        this.installedHost = installedHost;
        this.clock = clock;
        this.health = new LobbyHealthTracker(stabilityNanos);
        this.sceneRetired = sceneRetired;
    }

    Lifecycle lifecycle() { return lifecycle; }
    Stability stability() { return stability; }
    long generation() { return generation; }
    PublicLobbyRuntime active() { return active; }
    String failure() { return failure; }
    Diagnostic diagnostic() { return operationalDiagnostic; }

    LobbyPreparationStage stage() {
        return attempt != null && lifecycle == Lifecycle.PREPARING && attempt.preparation != null
            ? attempt.preparation.stage() : null;
    }

    boolean canRetryPreparation() { return lifecycle == Lifecycle.RETRY_WAIT; }
    boolean canRecheckPreparation() { return lifecycle == Lifecycle.RECOVERY_REQUIRED && attempt == null; }
    boolean stopping() { return lifecycle == Lifecycle.STOPPING || lifecycle == Lifecycle.STOPPED; }

    void start() {
        if (installed != null && lifecycle == Lifecycle.DISABLED) startAttempt();
    }

    boolean retryPreparation(long expectedGeneration, boolean recheck) {
        if (generation != expectedGeneration || !(recheck ? canRecheckPreparation() : canRetryPreparation())) return false;
        startAttempt();
        return true;
    }

    private void startAttempt() {
        var next = new Attempt();
        attempt = next;
        generation++;
        health.begin(installed.receipt().installationId(), generation, installedHost);
        lifecycle = Lifecycle.PREPARING;
        try {
            next.pin = installed.assets().retain();
            next.voice = VoiceRoutingRegistry.forServer(server).open(next.id);
            next.world = worlds.bindPrimaryLobby(installed, next.id);
            next.preparation = worlds.prepareInstalledLobby(next.world, installed, next.voice.sink(), clock);
            next.result = next.preparation.result();
            next.settled = next.preparation.settled();
            next.workersFinished = next.preparation.workersFinished();
            next.artifactCleanup = next.preparation.artifactCleanup();
        } catch (RuntimeException error) {
            failed(error);
        }
    }

    Optional<LobbyHealthCheckpoint> tickPreparationAndRuntime() {
        if (lifecycle == Lifecycle.RETRY_WAIT && clock.getAsLong() - retryAt >= 0) startAttempt();
        if (lifecycle == Lifecycle.PREPARING) tickPreparation();
        if (lifecycle != Lifecycle.READY) return Optional.empty();

        try {
            active.tick();
        } catch (RuntimeException error) {
            failed(error);
            return Optional.empty();
        }

        if (stability == Stability.NOT_OBSERVED) stability = Stability.OBSERVING;
        return health.successfulTick(clock.getAsLong());
    }

    void checkpointed() {
        runtimeRetry.resetAfterStableHealth();
        failure = null;
        operationalDiagnostic = null;
        stability = Stability.CHECKPOINTED;
    }

    void finishRetiredCleanup() {
        if (lifecycle == Lifecycle.CLEANING && cleanupAttempt()) {
            retryAt = clock.getAsLong() + runtimeRetry.delay();
            lifecycle = recoveryRequired ? Lifecycle.RECOVERY_REQUIRED : Lifecycle.RETRY_WAIT;
        }
    }

    private void tickPreparation() {
        var preparation = attempt.preparation;
        var timeouts = worlds.preparationTimeouts();
        long limit = switch (preparation.stage()) {
            case VERIFYING_ARTIFACTS -> timeouts.acousticMillis();
            case LOADING_CHUNKS -> timeouts.chunkLoadMillis();
            case ATTACHING_SCENE -> timeouts.sessionMillis();
        };
        if (preparation.timedOut(limit)) {
            failed(new LobbyPreparationTimeoutException(preparation.stage()));
            return;
        }
        if (!attempt.result.isDone() || !attempt.settled.isDone()
                || !attempt.workersFinished.isDone() || !attempt.artifactCleanup.isDone()) return;
        try {
            attempt.artifactCleanup.join();
            var runtime = new PublicLobbyRuntime(attempt.result.join(), installed.release(), SpatialContextKind.PUBLIC_LOBBY);
            worlds.releasePreparation(attempt.world);
            active = runtime;
            attempt.ready = true;
            lifecycle = Lifecycle.READY;
        } catch (RuntimeException error) {
            failed(error);
        }
    }

    void failed(RuntimeException error) {
        var decision = LobbyPreparationFailurePolicy.classify(error,
            stopping() || attempt != null && attempt.cancellationRequested);
        if (decision.disposition() == LobbyFailureDisposition.CANCELLED) {
            retire();
            return;
        }
        recoveryRequired = decision.disposition() == LobbyFailureDisposition.RECOVERY_REQUIRED;
        Throwable cause = decision.cause();
        String message = cause.toString();
        var reason = attempt != null && attempt.preparation != null
                && attempt.preparation.stage() == LobbyPreparationStage.VERIFYING_ARTIFACTS
            ? FailureReason.ARTIFACT_VERIFICATION : FailureReason.PREPARATION;
        if (cause instanceof NavigationCapacityException capacity)
            reason = capacity.reason() == NavigationCapacityException.Reason.BUSY
                ? FailureReason.CAPACITY_BUSY : FailureReason.CAPACITY_LIMIT;
        if (!message.equals(failure)) {
            operationalDiagnostic = new Diagnostic(reason, UUID.randomUUID());
            Veiled.LOGGER.warn("Primary lobby scene failed, incident {}", operationalDiagnostic.incidentId(), cause);
        }
        failure = message;
        runtimeRetry.failed();
        lifecycle = Lifecycle.CLEANING;
        retire();
    }

    private void retire() {
        health.retire();
        stability = Stability.NOT_OBSERVED;
        sceneRetired.run();
        if (attempt == null) return;
        if (active != null) {
            attempt.retiredRuntime = active;
            active = null;
        }
        try {
            retireResources();
        } catch (RuntimeException error) {
            reportCleanupFailure(error);
        }
    }

    private void retireResources() {
        if (attempt == null) return;
        if (attempt.voice != null) {
            attempt.voice.close();
            attempt.voice = null;
        }
        if (attempt.preparation != null && !attempt.ready && !attempt.cancellationRequested) {
            attempt.preparation.cancel();
            attempt.cancellationRequested = true;
        }
        var retired = attempt.retiredRuntime;
        if (retired == null) return;
        var scenes = ServerRuntime.get(server).scenes();
        for (var player : retired.occupants()) {
            if (lifecycle == Lifecycle.STOPPING) scenes.leave(player);
            else scenes.requestLobby(player);
            retired.forget(player);
        }
        attempt.retiredRuntime = null;
    }

    private boolean cleanupAttempt() {
        if (attempt == null) return true;
        try {
            retireResources();
            if (attempt.preparation != null && (!attempt.settled.isDone()
                    || !attempt.workersFinished.isDone() || !attempt.artifactCleanup.isDone())) return false;
            if (attempt.preparation != null) attempt.artifactCleanup.join();
            if (attempt.world != null) {
                worlds.release(attempt.world);
                attempt.world = null;
            }
            if (attempt.pin != null) {
                attempt.pin.close();
                attempt.pin = null;
            }
            attempt = null;
            cleanupReported = false;
            return true;
        } catch (Exception error) {
            reportCleanupFailure(error);
            return false;
        }
    }

    private void reportCleanupFailure(Exception error) {
        if (!cleanupReported) {
            operationalDiagnostic = new Diagnostic(FailureReason.CLEANUP, UUID.randomUUID());
            Veiled.LOGGER.warn("Primary lobby cleanup incomplete, incident {}", operationalDiagnostic.incidentId(), error);
        }
        cleanupReported = true;
    }

    void beginShutdown() {
        lifecycle = Lifecycle.STOPPING;
        retire();
    }

    boolean awaitPreparation(ShutdownDeadline deadline) {
        if (attempt == null || attempt.preparation == null) return true;
        var current = attempt;
        return deadline.await(server, () -> current.settled.isDone() && current.workersFinished.isDone()
            && current.artifactCleanup.isDone());
    }

    boolean finishShutdown() {
        if (!cleanupAttempt()) return false;
        lifecycle = Lifecycle.STOPPED;
        return true;
    }

    CompletableFuture<Void> detachShutdown() {
        CompletableFuture<Void> artifacts = CompletableFuture.completedFuture(null);
        retireResources();
        if (attempt != null && attempt.world != null) {
            artifacts = worlds.detachPrimaryLobbyForShutdown(attempt.world, attempt.pin).settled();
            attempt = null;
        } else if (!cleanupAttempt()) {
            throw new IllegalStateException("Primary lobby owner-thread cleanup is incomplete");
        }

        lifecycle = Lifecycle.STOPPED;
        return artifacts;
    }
}

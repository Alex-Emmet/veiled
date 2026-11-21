package net.methanium.veiled.server.lobby;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.api.LobbyWorlds;
import net.methanium.veiled.infrastructure.world.preparation.OwnedSpatialPreparation;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.lobby.LobbyStatus.Lifecycle;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap;
import net.methanium.veiled.server.spatial.VoiceContributionLease;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

public final class PublicLobbyCoordinator implements LobbyDestinationProvider {
    private final MinecraftServer server;
    private final LobbyWorlds worlds;
    private final PrimaryLobbyBootstrap bootstrap;
    private final LongSupplier clock;
    private static final class Attempt {
        final SpatialContextId id = SpatialContextId.create();
        VoiceContributionLease voice;
        AutoCloseable pin;
        RuntimeMap world;
        OwnedSpatialPreparation preparation;
        CompletableFuture<PreparedSpatialRuntime> result;
        CompletableFuture<Void> settled, workersFinished;
        PublicLobbyRuntime retiredRuntime;
        boolean ready;
        boolean cancellationRequested;
    }

    private Attempt attempt;
    private PublicLobbyRuntime active;
    private CompletableFuture<Void> readyWrite;
    private long generation;
    private long retryAt;
    private int consecutiveFailures;
    private Lifecycle lifecycle = Lifecycle.DISABLED;
    private boolean recoveryRequired;
    private boolean cleanupReported;
    private String failure;
    private String selectedRelease;

    public PublicLobbyCoordinator(MinecraftServer server, LobbyWorlds worlds, PrimaryLobbyBootstrap bootstrap,
            PublicLobbyConfig config) {
        this(server, worlds, bootstrap, config, System::nanoTime);
    }

    PublicLobbyCoordinator(MinecraftServer server, LobbyWorlds worlds, PrimaryLobbyBootstrap bootstrap,
            PublicLobbyConfig config, LongSupplier clock) {
        this.server = server;
        this.worlds = worlds;
        this.bootstrap = bootstrap;
        this.selectedRelease = config.release();
        this.clock = clock;
    }

    public boolean enabled() { return bootstrap != null; }
    public boolean owns(Level level) { return enabled() && level == server.overworld(); }

    public LobbyStatus lifecycleStatus() {
        return new LobbyStatus(lifecycle, selectedRelease,
            enabled() ? bootstrap.installed().release().releaseId() : null,
            active != null ? active.release().releaseId() : null,
            attempt != null && lifecycle == Lifecycle.PREPARING && attempt.preparation != null
                ? attempt.preparation.stage() : null, generation);
    }

    public void selectOnRestart(String releaseId) {
        requireServerThread();
        selectedRelease = releaseId;
    }

    public String status() {
        var status = lifecycleStatus();
        return "Lobby " + status.lifecycle() + ", selected=" + status.selectedRelease()
            + ", installed=" + status.installedRelease() + ", ready=" + status.readyRelease()
            + (status.stage() == null ? "" : ", stage=" + status.stage())
            + (failure == null ? "" : ", last failure=" + failure);
    }

    @Override public WorldLocation recoveryLocation() { return worlds.recoveryLocation(); }
    @Override public WorldLocation currentDestination() { return active != null ? active.destination() : recoveryLocation(); }
    @Override public Optional<PublicLobbyRuntime> readyLobby() { return Optional.ofNullable(active); }

    public void start() {
        requireServerThread();
        if (enabled() && lifecycle == Lifecycle.DISABLED) startAttempt();
    }

    private void startAttempt() {
        var installed = bootstrap.installed();
        var next = new Attempt();
        attempt = next;
        generation++;
        lifecycle = Lifecycle.PREPARING;
        try {
            next.pin = installed.assets().retain();
            next.voice = VoiceRoutingRegistry.forServer(server).open(next.id);
            next.world = worlds.bindPrimaryLobby(installed, next.id);
            next.preparation = worlds.prepareInstalledLobby(next.world, installed, next.voice.sink());
            next.result = next.preparation.result();
            next.settled = next.preparation.settled();
            next.workersFinished = next.preparation.workersFinished();
        } catch (RuntimeException error) {
            failed(error);
        }
    }

    public void tick() {
        requireServerThread();
        if (readyWrite != null && readyWrite.isDone()) settleReadyWrite();
        if (lifecycle == Lifecycle.RETRY_WAIT && readyWrite == null && clock.getAsLong() - retryAt >= 0) startAttempt();
        if (lifecycle == Lifecycle.PREPARING) tickPreparation();
        if (lifecycle == Lifecycle.READY) {
            try {
                active.tick();
            } catch (RuntimeException error) {
                failed(error);
            }
        }
        if (lifecycle == Lifecycle.CLEANING && cleanupAttempt()) {
            retryAt = clock.getAsLong() + retryDelay(consecutiveFailures);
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
        if (clock.getAsLong() - preparation.stageStartedNanos() > TimeUnit.MILLISECONDS.toNanos(limit)) {
            failed(new IllegalStateException("Lobby preparation timed out at " + preparation.stage()));
            return;
        }
        if (!attempt.result.isDone() || !attempt.settled.isDone() || !attempt.workersFinished.isDone()) return;
        try {
            var runtime = new PublicLobbyRuntime(attempt.result.join(),
                bootstrap.installed().release(), attempt.voice, attempt.pin);
            worlds.releasePreparation(attempt.world);
            active = runtime;
            attempt.ready = true;
            lifecycle = Lifecycle.READY;
            consecutiveFailures = 0;
            failure = null;
            readyWrite = bootstrap.markReady();
        } catch (RuntimeException error) {
            failed(error);
        }
    }

    private void settleReadyWrite() {
        try {
            readyWrite.join();
        } catch (java.util.concurrent.CompletionException error) {
            failure = "Last-ready receipt: " + error.getCause();
            Veiled.LOGGER.error("Could not record primary lobby readiness", error.getCause());
        } finally {
            readyWrite = null;
        }
    }

    private void failed(RuntimeException error) {
        Throwable cause = error;
        while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) cause = cause.getCause();
        recoveryRequired = cause instanceof net.methanium.veiled.map.validation.MapCompilationException
            || cause instanceof java.io.IOException && attempt != null && attempt.preparation != null
                && attempt.preparation.stage() == LobbyPreparationStage.VERIFYING_ARTIFACTS;
        String message = cause.toString();
        if (!message.equals(failure)) Veiled.LOGGER.warn("Primary lobby scene failed", cause);
        failure = message;
        consecutiveFailures = Math.min(7, consecutiveFailures + 1);
        lifecycle = Lifecycle.CLEANING;
        retire();
    }

    private void retire() {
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
                    || !attempt.workersFinished.isDone())) return false;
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
        if (!cleanupReported) Veiled.LOGGER.warn("Primary lobby still owns resources after a cleanup failure", error);
        cleanupReported = true;
    }

    private static long retryDelay(int failures) {
        return TimeUnit.MILLISECONDS.toNanos(Math.min(30_000L, 250L << failures));
    }

    public void beginShutdown() {
        requireServerThread();
        lifecycle = Lifecycle.STOPPING;
        retire();
    }

    public void finishShutdown() {
        requireServerThread();
        retire();
        if (attempt != null && !attempt.ready && attempt.preparation != null && !attempt.cancellationRequested) {
            retireResources();
        }
        if (attempt != null && attempt.preparation != null) {
            var current = attempt;
            server.managedBlock(() -> current.settled.isDone() && current.workersFinished.isDone());
        }
        if (readyWrite != null) settleReadyWrite();
        if (!cleanupAttempt()) throw new IllegalStateException("Primary lobby cleanup remains pending");
        lifecycle = Lifecycle.STOPPED;
    }

    public net.methanium.veiled.infrastructure.world.preparation.PreparationLimits placementLimits() {
        return worlds.preparationLimits();
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Lobby lifecycle requires the server thread");
    }
}

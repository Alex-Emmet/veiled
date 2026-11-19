package net.methanium.veiled.server.lobby;

import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;

import java.util.*;
import java.util.concurrent.*;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.spatial.*;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.infrastructure.world.*;
import net.minecraft.server.MinecraftServer;

public final class PublicLobbyCoordinator implements LobbyDestinationProvider {
    private final MinecraftServer server;
    private final net.methanium.veiled.infrastructure.world.api.LobbyWorlds worlds;
    private final LobbyReleaseStore releases;
    private final PublicLobbyConfig config;
    private static final class Attempt {
        final SpatialContextId id = SpatialContextId.create();
        final long generation, started = System.nanoTime();
        VoiceContributionLease voice;
        AutoCloseable pin;
        RuntimeMap world;
        LobbyRelease release;
        CompletableFuture<Void> settled;
        Attempt(long generation) { this.generation = generation; }
    }
    private final List<Attempt> cleanup = new ArrayList<>();
    private Attempt pending;
    private PublicLobbyRuntime active;
    private long generation;
    private boolean started, stopping;
    private String failure;

    public PublicLobbyCoordinator(MinecraftServer server, net.methanium.veiled.infrastructure.world.api.LobbyWorlds worlds, LobbyReleaseStore releases, PublicLobbyConfig config) {
        this.server = server; this.worlds = worlds; this.releases = releases; this.config = config;
    }
    public boolean enabled() { return config.enabled(); }
    public boolean owns(net.minecraft.world.level.Level level) {
        return active != null && active.prepared().world().level() == level || pending != null && pending.world != null && pending.world.level() == level
            || cleanup.stream().anyMatch(attempt -> attempt.world != null && attempt.world.level() == level);
    }
    public String status() {
        String state = stopping ? "Stopping" : active != null ? "Ready: " + active.release().releaseId()
            + ", dimension=" + active.prepared().world().level().dimension().identifier()
            + ", context=" + active.prepared().acoustics().contextId().value()
            + ", metadata=" + active.release().definition().revision() + ", artifacts=" + active.release().definition().artifactRevision()
            + ", occupants=" + active.occupants().size()
            : failure != null ? failure : pending != null ? "Preparing " + config.release() : "Disabled";
        return state + ", deferred cleanup=" + cleanup.size();
    }
    @Override public WorldLocation recoveryLocation() { return worlds.recoveryLocation(); }
    @Override public WorldLocation currentDestination() { return !stopping && active != null ? active.destination() : recoveryLocation(); }
    @Override public Optional<PublicLobbyRuntime> readyLobby() { return stopping ? Optional.empty() : Optional.ofNullable(active); }

    public void start() {
        if (!server.isSameThread()) throw new IllegalStateException("Lobby start requires server thread");
        if (started || stopping) throw new IllegalStateException("Lobby startup already attempted");
        started = true;
        if (!config.enabled()) return;
        var attempt = new Attempt(++generation);
        pending = attempt;
        CompletableFuture<PreparedSpatialRuntime> ready;
        try {
            attempt.voice = VoiceRoutingRegistry.forServer(server).open(attempt.id);
            ready = worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_READ, () -> {
                attempt.release = releases.read(config.release());
                var map = attempt.release.definition();
                attempt.pin = worlds.artifactPins().pin(map.worldTemplateId(), map.artifactRevision());
                releases.verify(attempt.release);
                return attempt.release;
            }).thenComposeAsync(release -> {
                requireCurrent(attempt);
                return worlds.createLobbyWorldAsync(release.definition(), attempt.id);
            }, server).thenComposeAsync(world -> {
                attempt.world = world;
                requireCurrent(attempt);
                return worlds.prepareLobbyWorld(world, attempt.release, attempt.voice.sink());
            }, server);
        } catch (RuntimeException failed) {
            ready = CompletableFuture.failedFuture(failed);
        }
        attempt.settled = ready.handleAsync((prepared, error) -> {
            try {
                if (error != null) throw new CompletionException(error);
                requireCurrent(attempt);
                var runtime = new PublicLobbyRuntime(prepared, attempt.release, attempt.voice, attempt.pin);
                worlds.releasePreparation(attempt.world);
                active = runtime;
                attempt.world = null; attempt.voice = null; attempt.pin = null;
            } catch (RuntimeException failed) {
                failure = "Lobby " + config.release() + " unavailable: " + failed.getMessage();
                net.methanium.veiled.Veiled.LOGGER.error(failure, failed);
                cleanup.add(attempt);
            }
            if (pending == attempt) pending = null;
            retryCleanup();
            return null;
        }, server);
    }
    private void requireCurrent(Attempt attempt) {
        if (stopping || attempt.generation != generation) throw new CancellationException("Lobby startup retired");
    }
    public void tick() {
        if (pending != null && pending.generation == generation
                && System.nanoTime() - pending.started > TimeUnit.MILLISECONDS.toNanos(worlds.preparationTimeouts().acousticMillis())) {
            generation++;
            failure = "Lobby " + config.release() + " startup timed out";
            cancelPending(pending);
        }
        if (active != null && !stopping) active.tick();
        retryCleanup();
    }
    private void retryCleanup() {
        for (var attempt : List.copyOf(cleanup)) try {
            if (attempt.voice != null) attempt.voice.close();
            if (attempt.world != null) { worlds.release(attempt.world); attempt.world = null; }
            if (attempt.pin != null) { attempt.pin.close(); attempt.pin = null; }
            cleanup.remove(attempt);
        } catch (Exception error) {
            net.methanium.veiled.Veiled.LOGGER.warn("Lobby cleanup retained for retry", error);
        }
    }
    public void beginShutdown() {
        stopping = true; generation++;
        if (pending != null) {
            cancelPending(pending);
        }
        if (active != null) active.revoke();
    }
    private void cancelPending(Attempt attempt) {
        worlds.cancelLobbyWorldCreation(attempt.id);
        if (attempt.world != null) worlds.cancelPreparation(attempt.world);
        if (attempt.voice != null) attempt.voice.close();
    }
    public void finishShutdown() {
        if (pending != null && pending.settled != null) server.managedBlock(pending.settled::isDone);
        if (active != null) {
            worlds.release(active.prepared().world());
            try { active.released(); } catch (Exception error) { throw new IllegalStateException("Cannot release lobby pin", error); }
            active = null;
        }
        retryCleanup();
        if (!cleanup.isEmpty()) throw new IllegalStateException("Lobby cleanup remains pending");
    }
}

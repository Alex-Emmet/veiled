package net.methanium.veiled.server;

import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import java.util.List;
import java.util.UUID;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;


public final class MapPreviewCoordinator {
    public record PreviewDiagnostics(int pending, int active, int deferred, int cancelled) {}

    public PreviewDiagnostics diagnostics() {
        return new PreviewDiagnostics(pendingPreviews.size(), mapPreviews.size(),
            deferredPreviewCleanup.size(), cancelledPreviews.size());
    }
    record Inputs(net.minecraft.server.MinecraftServer server, Runnable requireWaiting, boolean hosted,
            net.methanium.veiled.map.authoring.MapAdministrationService editors,
            net.methanium.veiled.map.runtime.MapEditorWorldController editorWorlds,
            net.methanium.veiled.map.persistence.MapRepository maps, net.methanium.veiled.infrastructure.world.api.PreviewWorlds worlds,
            net.methanium.veiled.server.lobby.LobbyReleaseStore releases,
            net.methanium.veiled.server.spatial.PlayerSceneTransitionService scenes) {}
    private final Inputs inputs;
    final Map<UUID, ActivePreview> mapPreviews = new HashMap<>();
    final Map<UUID, PendingPreview> pendingPreviews = new HashMap<>();
    final Set<UUID> cancelledPreviews = new HashSet<>();
    final Map<String, RuntimeMap> deferredPreviewCleanup = new HashMap<>();
    private final Set<String> releasedPreviewWorlds = new HashSet<>();
    private final Map<String, net.methanium.veiled.server.lobby.PublicLobbyRuntime> compiledPreviews = new HashMap<>();
    private final Map<String, AutoCloseable> previewPins = new HashMap<>();
    private final Map<String, net.methanium.veiled.server.spatial.VoiceContributionLease> previewVoices = new HashMap<>();
    private record ActivePreview(ServerPlayer player, RuntimeMap runtime) {}
    private static final class PendingPreview {
        private final ServerPlayer player;
        private RuntimeMap runtime;
        private CompletableFuture<Void> ready;
        PendingPreview(ServerPlayer player) { this.player = player; }
        RuntimeMap runtime() { return runtime; }
        CompletableFuture<Void> ready() { return ready; }
    }

    MapPreviewCoordinator(Inputs inputs) { this.inputs = inputs; }

    public void gotoMap(UUID playerId, String id) {
        inputs.requireWaiting().run();
        if (inputs.hosted()) throw VeiledOperationException.translated("error.veiled.map.private_preview_unavailable");
        if (inputs.editors().hasActiveSession(playerId) || inputs.editorWorlds().hasPendingPreparation(playerId)) {
            throw VeiledOperationException.translated("error.veiled.map.preview_requires_closed_editor");
        }
        MapDefinition map = inputs.maps().get(id);
        ServerPlayer player = inputs.server().getPlayerList().getPlayer(playerId);
        if (map == null) throw new IllegalArgumentException("Unknown map: " + id);
        var source = net.methanium.veiled.infrastructure.world.SelectedMapSource.publication(inputs.maps(), map).orElse(null);
        requireUsableMapWorld(map);
        if (player == null) throw new IllegalArgumentException("Player is offline");
        if (pendingPreviews.containsKey(playerId)) {
            throw new IllegalStateException("A map preview is still loading");
        }
        releaseMapPreview(playerId);
        PendingPreview pending = new PendingPreview(player);
        boolean compiled = map.kind() == net.methanium.veiled.map.model.MapKind.LOBBY;
        var context = net.methanium.veiled.spatial.SpatialContextId.create();
        var pin = compiled ? inputs.worlds().artifactPins().pin(map.worldTemplateId(), map.artifactRevision()) : null;
        var voice = compiled ? net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(inputs.server()).open(context) : null;
        var release = compiled ? inputs.worlds().submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_READ,
            () -> source == null ? inputs.releases().previewSnapshot("preview-" + context.value(), map)
                : inputs.releases().previewSnapshot("preview-" + context.value(), map, source.publicationId()))
            : CompletableFuture.<net.methanium.veiled.server.lobby.LobbyRelease>completedFuture(null);
        pending.ready = release.thenComposeAsync(verified -> source == null ? inputs.worlds().createPreviewWorldAsync(map, playerId)
            : inputs.worlds().createPreviewWorldAsync(map, playerId, source), inputs.server()).thenComposeAsync(runtime -> {
            pending.runtime = runtime;
            if (compiled) {
                previewPins.put(runtime.runtimeId(), pin);
                previewVoices.put(runtime.runtimeId(), voice);
                return inputs.worlds().prepareCompiledPreview(runtime, release.join(), context, voice.sink()).thenAcceptAsync(prepared -> {
                    compiledPreviews.put(runtime.runtimeId(), new net.methanium.veiled.server.lobby.PublicLobbyRuntime(prepared,
                        release.join(), net.methanium.veiled.spatial.SpatialContextKind.PREVIEW));
                }, inputs.server());
            }
            return cancelledPreviews.contains(playerId) ? CompletableFuture.completedFuture(null)
                : inputs.worlds().preparePreviewWorld(runtime);
        }, inputs.server()).whenCompleteAsync((ignored, failure) -> {
            if (failure != null && pending.runtime == null && compiled) {
                voice.close();
                try { pin.close(); } catch (Exception error) { failure.addSuppressed(error); }
            }
        }, inputs.server());
        pendingPreviews.put(playerId, pending);
    }

    void finishPendingPreviews() {
        for (var runtime : List.copyOf(compiledPreviews.values())) runtime.tick();
        for (var entry : List.copyOf(pendingPreviews.entrySet())) {
            UUID playerId = entry.getKey();
            PendingPreview pending = entry.getValue();
            if (!pending.ready().isDone()) continue;
            pendingPreviews.remove(playerId, pending);
            boolean cancelled = cancelledPreviews.remove(playerId);
            try {
                pending.ready().join();
                ServerPlayer player = inputs.server().getPlayerList().getPlayer(playerId);
                if (!cancelled && player == pending.player) {
                    inputs.scenes().leave(player);
                    MinecraftPlayerAdapter.teleport(player, pending.runtime().level(),
                        pending.runtime().definition().daySpawn());
                    inputs.worlds().releasePreparation(pending.runtime());
                    var compiled = compiledPreviews.get(pending.runtime().runtimeId());
                    player.setGameMode(compiled == null ? GameType.CREATIVE : GameType.ADVENTURE);
                    if (compiled != null) compiled.admit(player);
                    mapPreviews.put(playerId, new ActivePreview(player, pending.runtime()));
                    continue;
                }
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error("Could not prepare map preview for {}", playerId, failure);
            }
            if (pending.runtime() == null) continue;
            try {
                evacuatePreviewRuntime(pending.runtime());
                if (!advanceRuntimeRelease(pending.runtime(), false)) deferPreviewCleanup(pending.runtime());
            }
            catch (RuntimeException failure) {
                deferredPreviewCleanup.put(pending.runtime().runtimeId(), pending.runtime());
                net.methanium.veiled.Veiled.LOGGER.error("Could not release unfinished preview {}",
                    pending.runtime().runtimeId(), failure);
            }
        }
    }

    void requireUsableMapWorld(MapDefinition map) {
        if (net.methanium.veiled.map.persistence.MapDefinitionMigration.isLegacyWorldReference(map)) {
            throw VeiledOperationException.translated("error.veiled.map.legacy_world_reference",
                map.id(), map.worldTemplateId());
        }
        if (net.methanium.veiled.infrastructure.world.SelectedMapSource.publication(inputs.maps(), map).isEmpty()
                && inputs.worlds().templateState(map) != net.methanium.veiled.infrastructure.world.WorldState.AVAILABLE) {
            throw VeiledOperationException.translated("error.veiled.map.missing_template",
                map.id(), map.worldTemplateId() + "@" + map.artifactRevision());
        }
    }

    boolean hasAnyRuntimeOrCleanup() {
        return !pendingPreviews.isEmpty() || !mapPreviews.isEmpty() || !deferredPreviewCleanup.isEmpty();
    }

    boolean hasActivePreview(UUID playerId) { return mapPreviews.containsKey(playerId); }
    boolean hasPendingPreview(UUID playerId) { return pendingPreviews.containsKey(playerId); }

    public boolean hasMapPreview(UUID playerId) {
        return mapPreviews.containsKey(playerId) || pendingPreviews.containsKey(playerId);
    }

    boolean owns(ServerPlayer player) {
        var active = mapPreviews.get(player.getUUID());
        var pending = pendingPreviews.get(player.getUUID());
        return active != null && active.player() == player || pending != null && pending.player == player;
    }

    void forget(ServerPlayer player) {
        for (var runtime : compiledPreviews.values()) runtime.forget(player);
        var id = player.getUUID();
        var pending = pendingPreviews.get(id);
        if (pending != null && pending.player == player) cancelledPreviews.add(id);
        var active = mapPreviews.get(id);
        if (active != null && active.player() == player && mapPreviews.remove(id, active))
            deferPreviewCleanup(active.runtime());
    }

    public void exitMapPreview(UUID playerId) {
        if (pendingPreviews.containsKey(playerId)) cancelledPreviews.add(playerId);
        else releaseMapPreview(playerId);
    }

    void releaseMapPreview(UUID playerId) {
        PendingPreview pending = pendingPreviews.get(playerId);
        if (pending != null) throw new IllegalStateException("Map preview is still loading");
        var active = mapPreviews.get(playerId);
        if (active == null) return;
        var preview = active.runtime();
        try {
            ServerPlayer player = inputs.server().getPlayerList().getPlayer(playerId);
            if (player == active.player() && player.level() == preview.level()) {
                inputs.scenes().enterLobby(player);
                persistPlayer(player);
            }
            if (!advanceRuntimeRelease(preview, false)) deferPreviewCleanup(preview);
            mapPreviews.remove(playerId, active);
        } catch (RuntimeException failure) {
            mapPreviews.putIfAbsent(playerId, active);
            throw failure;
        }
    }

    void persistPlayer(ServerPlayer player) {
        ((net.methanium.veiled.mixin.persistence.PlayerListDataAccess) inputs.server().getPlayerList())
            .veiled$playerDataStorage().save(player);
    }

    void deferDisconnectedPreview(UUID playerId) {
        if (pendingPreviews.containsKey(playerId)) cancelledPreviews.add(playerId);
        var preview = mapPreviews.remove(playerId);
        if (preview != null) deferPreviewCleanup(preview.runtime());
    }

    private void deferPreviewCleanup(RuntimeMap preview) {
        RuntimeMap existing = deferredPreviewCleanup.putIfAbsent(preview.runtimeId(), preview);
        if (existing != null && existing != preview) {
            throw new IllegalStateException("Preview runtime cleanup collision: " + preview.runtimeId());
        }
    }

    int releaseEmptyDeferredPreviews() {
        int released = 0;
        for (RuntimeMap runtime : List.copyOf(deferredPreviewCleanup.values())) {
            if (!runtime.level().players().isEmpty()) continue;
            try {
                if (!advanceRuntimeRelease(runtime, false)) continue;
                deferredPreviewCleanup.remove(runtime.runtimeId(), runtime);
                released++;
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error("Could not release deferred preview runtime {}",
                    runtime.runtimeId(), failure);
            }
        }
        return released;
    }

    int retryDeferredPreviews() {
        return retryDeferredPreviews(false);
    }

    private int retryDeferredPreviews(boolean shuttingDown) {
        int released = 0;
        RuntimeException failure = null;
        for (RuntimeMap runtime : List.copyOf(deferredPreviewCleanup.values())) {
            try {
                evacuatePreviewRuntime(runtime);
                if (!advanceRuntimeRelease(runtime, shuttingDown)) continue;
                deferredPreviewCleanup.remove(runtime.runtimeId(), runtime);
                released++;
            } catch (RuntimeException exception) {
                failure = MatchShutdownCoordinator.appendFailure(failure, exception);
            }
        }
        if (failure != null) throw failure;
        return released;
    }

    void evacuatePreviewRuntime(RuntimeMap runtime) {
        for (ServerPlayer player : List.copyOf(runtime.level().players())) {
            inputs.scenes().enterLobby(player);
            persistPlayer(player);
        }
    }

    boolean clearMapPreviews(net.methanium.veiled.server.lifecycle.ShutdownDeadline deadline) {
        cancelledPreviews.addAll(pendingPreviews.keySet());
        for (PendingPreview pending : List.copyOf(pendingPreviews.values())) {
            if (!deadline.await(inputs.server(), pending.ready()::isDone)) return false;
        }
        finishPendingPreviews();
        RuntimeException failure = null;
        for (UUID editor : List.copyOf(mapPreviews.keySet())) {
            try {
                releaseMapPreview(editor);
            } catch (RuntimeException exception) {
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }
        if (failure != null) throw failure;
        return deadline.await(inputs.server(), () -> {
            retryDeferredPreviews(true);
            return deferredPreviewCleanup.isEmpty();
        });
    }

    private boolean advanceRuntimeRelease(RuntimeMap runtime, boolean shuttingDown) {
        String id = runtime.runtimeId();
        if (!releasedPreviewWorlds.contains(id)) {
            compiledPreviews.remove(id);
            var voice = previewVoices.get(id);
            if (voice != null) {
                voice.close();
                previewVoices.remove(id);
            }
            boolean released = shuttingDown ? inputs.worlds().advanceShutdownRelease(runtime)
                : inputs.worlds().advanceRelease(runtime);
            if (!released) return false;
            releasedPreviewWorlds.add(id);
        }
        var pin = previewPins.get(id);
        if (pin != null) try { pin.close(); } catch (Exception failure) { throw new IllegalStateException("Cannot release preview artifacts", failure); }
        previewPins.remove(id);
        releasedPreviewWorlds.remove(id);
        return true;
    }

    boolean requestNavigation(ServerPlayer player, UUID context, long sequence, String hash, NavigationTransferAddress page) {
        for (var runtime : compiledPreviews.values()) if (runtime.prepared().acoustics().contextId().value().equals(context)) {
            runtime.requestNavigation(player, context, sequence, hash, page);
            return true;
        }
        return false;
    }
    public net.methanium.veiled.server.lobby.PublicLobbyRuntime compiledRuntime(net.minecraft.world.level.Level level) {
        return compiledPreviews.values().stream().filter(runtime -> runtime.prepared().world().level() == level).findFirst().orElse(null);
    }
}

package net.methanium.veiled.server;

import java.util.List;
import java.util.UUID;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.world.WorldLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;


final class MapPreviewCoordinator {
    record PreviewDiagnostics(int pending, int active, int deferred, int cancelled) {}

    PreviewDiagnostics diagnostics() {
        return new PreviewDiagnostics(pendingPreviews.size(), mapPreviews.size(),
            deferredPreviewCleanup.size(), cancelledPreviews.size());
    }
    private final GameManager manager;
    final java.util.Map<UUID, RuntimeMap> mapPreviews = new java.util.HashMap<>();
    final Map<UUID, PendingPreview> pendingPreviews = new HashMap<>();
    final Set<UUID> cancelledPreviews = new HashSet<>();
    final Map<String, RuntimeMap> deferredPreviewCleanup = new HashMap<>();
    private static final class PendingPreview {
        private RuntimeMap runtime;
        private CompletableFuture<Void> ready;
        RuntimeMap runtime() { return runtime; }
        CompletableFuture<Void> ready() { return ready; }
    }

    MapPreviewCoordinator(GameManager manager) { this.manager = manager; }

    void gotoMap(UUID playerId, String id) {
        manager.requireWaiting();
        if (manager.installedSources()) throw VeiledOperationException.translated("error.veiled.map.private_preview_unavailable");
        if (manager.mapAdmin.hasActiveSession(playerId) || manager.editorWorlds.hasPendingPreparation(playerId)) {
            throw VeiledOperationException.translated("error.veiled.map.preview_requires_closed_editor");
        }
        MapDefinition map = manager.maps.get(id);
        ServerPlayer player = manager.server.getPlayerList().getPlayer(playerId);
        if (map == null) throw new IllegalArgumentException("Unknown map: " + id);
        requireUsableMapWorld(map);
        if (player == null) throw new IllegalArgumentException("Player is offline");
        if (pendingPreviews.containsKey(playerId)) {
            throw new IllegalStateException("A map preview is still loading");
        }
        releaseMapPreview(playerId);
        PendingPreview pending = new PendingPreview();
        pending.ready = manager.worldHost.createPreviewWorldAsync(map, playerId).thenCompose(runtime -> {
            pending.runtime = runtime;
            return cancelledPreviews.contains(playerId) ? CompletableFuture.completedFuture(null)
                : manager.worldHost.preparePreviewWorld(runtime);
        });
        pendingPreviews.put(playerId, pending);
    }

    void finishPendingPreviews() {
        for (var entry : List.copyOf(pendingPreviews.entrySet())) {
            UUID playerId = entry.getKey();
            PendingPreview pending = entry.getValue();
            if (!pending.ready().isDone()) continue;
            pendingPreviews.remove(playerId, pending);
            boolean cancelled = cancelledPreviews.remove(playerId);
            try {
                pending.ready().join();
                ServerPlayer player = manager.server.getPlayerList().getPlayer(playerId);
                if (!cancelled && player != null) {
                    MinecraftPlayerAdapter.teleport(player, pending.runtime().level(),
                        pending.runtime().definition().daySpawn());
                    manager.worldHost.releasePreparation(pending.runtime());
                    player.setGameMode(GameType.CREATIVE);
                    mapPreviews.put(playerId, pending.runtime());
                    continue;
                }
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error("Could not prepare map preview for {}", playerId, failure);
            }
            if (pending.runtime() == null) continue;
            try {
                evacuatePreviewRuntime(pending.runtime());
                manager.worldHost.release(pending.runtime());
            }
            catch (RuntimeException failure) {
                deferredPreviewCleanup.put(pending.runtime().runtimeId(), pending.runtime());
                net.methanium.veiled.Veiled.LOGGER.error("Could not release unfinished preview {}",
                    pending.runtime().runtimeId(), failure);
            }
        }
    }

    void requireUsableMapWorld(MapDefinition map) {
        if (net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)) {
            throw VeiledOperationException.translated("error.veiled.map.legacy_world_reference",
                map.id(), map.worldTemplateId());
        }
        if (manager.worldHost.templateState(map) != net.methanium.veiled.world.WorldState.AVAILABLE) {
            throw VeiledOperationException.translated("error.veiled.map.missing_template",
                map.id(), map.worldTemplateId() + "@" + map.artifactRevision());
        }
    }

    boolean hasMapPreview(UUID playerId) {
        return mapPreviews.containsKey(playerId) || pendingPreviews.containsKey(playerId);
    }

    void exitMapPreview(UUID playerId) {
        if (pendingPreviews.containsKey(playerId)) cancelledPreviews.add(playerId);
        else releaseMapPreview(playerId);
    }

    void releaseMapPreview(UUID playerId) {
        PendingPreview pending = pendingPreviews.get(playerId);
        if (pending != null) throw new IllegalStateException("Map preview is still loading");
        RuntimeMap preview = mapPreviews.get(playerId);
        if (preview == null) return;
        try {
            ServerPlayer player = manager.server.getPlayerList().getPlayer(playerId);
            if (player != null && player.level() == preview.level()) {
                WorldLocation lobby = manager.worldHost.lobby();
                player.setGameMode(GameType.ADVENTURE);
                PlayerPersistenceAnchor.evacuate(player, lobby);
                persistPlayer(player);
            }
            manager.worldHost.release(preview);
            mapPreviews.remove(playerId, preview);
        } catch (RuntimeException failure) {
            mapPreviews.putIfAbsent(playerId, preview);
            throw failure;
        }
    }

    void persistPlayer(ServerPlayer player) {
        ((net.methanium.veiled.mixin.PlayerListDataAccess) manager.server.getPlayerList())
            .veiled$playerDataStorage().save(player);
    }

    void deferDisconnectedPreview(UUID playerId) {
        if (pendingPreviews.containsKey(playerId)) cancelledPreviews.add(playerId);
        RuntimeMap preview = mapPreviews.remove(playerId);
        if (preview == null) return;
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
                manager.worldHost.release(runtime);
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
        int released = 0;
        RuntimeException failure = null;
        for (RuntimeMap runtime : List.copyOf(deferredPreviewCleanup.values())) {
            try {
                evacuatePreviewRuntime(runtime);
                manager.worldHost.release(runtime);
                deferredPreviewCleanup.remove(runtime.runtimeId(), runtime);
                released++;
            } catch (RuntimeException exception) {
                failure = manager.shutdown.appendFailure(failure, exception);
            }
        }
        if (failure != null) throw failure;
        return released;
    }

    void cleanupDeferredPreviewsOnShutdown() {
        RuntimeException failure = null;
        for (RuntimeMap runtime : List.copyOf(deferredPreviewCleanup.values())) {
            try {
                evacuatePreviewRuntime(runtime);
                manager.worldHost.release(runtime);
                deferredPreviewCleanup.remove(runtime.runtimeId(), runtime);
            } catch (RuntimeException exception) {
                failure = manager.shutdown.appendFailure(failure, exception);
            }
        }
        if (failure != null) throw failure;
    }

    void evacuatePreviewRuntime(RuntimeMap runtime) {
        WorldLocation lobby = manager.worldHost.lobby();
        for (ServerPlayer player : List.copyOf(runtime.level().players())) {
            player.setGameMode(GameType.ADVENTURE);
            PlayerPersistenceAnchor.evacuate(player, lobby);
            persistPlayer(player);
        }
    }

    void clearMapPreviews() {
        cancelledPreviews.addAll(pendingPreviews.keySet());
        for (PendingPreview pending : List.copyOf(pendingPreviews.values())) {
            manager.server.managedBlock(pending.ready()::isDone);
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
    }
}

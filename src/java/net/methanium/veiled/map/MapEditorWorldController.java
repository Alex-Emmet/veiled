package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.server.MinecraftPlayerAdapter;
import net.methanium.veiled.server.PlayerPersistenceAnchor;
import net.methanium.veiled.mixin.PlayerListDataAccess;
import net.methanium.veiled.world.WorldHost;
import net.methanium.veiled.world.WorldLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class MapEditorWorldController {
    private final MapAdministrationService maps;
    private final MapRepository repository;
    private final WorldHost worlds;
    private final MapRevisionCommitter revisionCommitter;
    private final EditorRuntimeRegistry runtimes;
    private final Map<String, RuntimeMap> deferredCleanup = new HashMap<>();

    public MapEditorWorldController(MapAdministrationService maps, MapRepository repository, WorldHost worlds,
            MapRevisionCommitter revisionCommitter, EditorRuntimeRegistry runtimes) {
        this.maps = maps;
        this.repository = repository;
        this.worlds = worlds;
        this.revisionCommitter = revisionCommitter;
        this.runtimes = runtimes;
    }

    public void open(ServerPlayer editor, String mapId) {
        maps.requireCanEdit(editor, mapId);
        MapDefinition definition = repository.require(mapId);
        if (MapDefinitionMigration.isLegacyWorldReference(definition)) {
            throw new IllegalStateException("Map '" + mapId + "' still references the legacy Minecraft dimension '"
                + definition.worldTemplateId() + "'. Migrate its world before editing it.");
        }
        if (worlds.templateState(definition) != net.methanium.veiled.world.WorldState.AVAILABLE) {
            throw new IllegalStateException("Map '" + mapId + "' is missing template "
                + definition.worldTemplateId() + "@" + definition.revision());
        }
        RuntimeMap runtime = worlds.createEditorWorld(definition, editor.getUUID());
        try {
            maps.edit(editor, mapId);
            runtimes.bind(editor.getUUID(), runtime);
            editor.setGameMode(GameType.CREATIVE);
            MinecraftPlayerAdapter.teleport(editor, runtime.level(), definition.daySpawn());
        } catch (RuntimeException failure) {
            runtimes.remove(editor.getUUID(), runtime);
            try { maps.abandon(editor.getUUID()); }
            catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            try { discard(editor, runtime); }
            catch (RuntimeException cleanup) {
                deferredCleanup.put(runtime.runtimeId(), runtime);
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    public void migrateLegacy(ServerPlayer administrator, String mapId) {
        MapDefinition legacy = repository.requireForMigration(mapId);
        if (!MapDefinitionMigration.isLegacyWorldReference(legacy)) {
            throw new IllegalStateException("Map does not use a legacy world reference");
        }
        RuntimeMap runtime = worlds.createMigrationWorld(legacy, administrator.getUUID());
        MapDefinition migrated = new MapDefinition(MapDefinition.CURRENT_SCHEMA, legacy.id(), legacy.displayName(),
            legacy.id(), legacy.playArea(), legacy.daySpawn(), legacy.playerSlots(), legacy.executionPositions(),
            Math.max(1L, legacy.revision() + 1L));
        RuntimeException failure = null;
        try {
            revisionCommitter.commit(runtime, migrated, () -> repository.save(migrated));
        } catch (RuntimeException exception) {
            failure = exception;
        }
        try {
            worlds.release(runtime);
        } catch (RuntimeException cleanup) {
            deferredCleanup.put(runtime.runtimeId(), runtime);
            if (failure == null) failure = new IllegalStateException("Map migration " + mapId
                + " was saved, but runtime " + runtime.runtimeId()
                + " could not be released. Retry with /veiled map cleanup-runtimes.", cleanup);
            else failure.addSuppressed(cleanup);
        }
        if (failure != null) throw failure;
    }

    public void create(ServerPlayer editor, String mapId, double radius) {
        maps.requireCanCreate(editor, mapId);
        initializeNewEditor(editor, mapId, worlds.createNewEditorWorld(mapId, editor.getUUID(), radius));
    }

    public void create(ServerPlayer editor, String mapId, double radius, net.methanium.veiled.world.WorldSource source) {
        maps.requireCanCreate(editor, mapId);
        initializeNewEditor(editor, mapId, worlds.createNewEditorWorldFrom(mapId, editor.getUUID(), radius, source));
    }

    public void cloneMap(ServerPlayer editor, String sourceId, String targetId) {
        maps.requireCanCreate(editor, targetId);
        MapDefinition source = repository.require(sourceId);
        if (worlds.templateState(source) != net.methanium.veiled.world.WorldState.AVAILABLE) {
            throw new IllegalStateException("Source map template is unavailable");
        }
        RuntimeMap runtime = worlds.createForkEditorWorld(source, targetId, editor.getUUID());
        try {
            MapDraft draft = MapDraft.fork(targetId, source);
            maps.create(editor, draft);
            runtimes.bind(editor.getUUID(), runtime);
            editor.setGameMode(GameType.CREATIVE);
            MinecraftPlayerAdapter.teleport(editor, runtime.level(), draft.daySpawn());
        } catch (RuntimeException failure) {
            runtimes.remove(editor.getUUID(), runtime);
            try { maps.abandon(editor.getUUID()); }
            catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            try { discard(editor, runtime); }
            catch (RuntimeException cleanup) {
                deferredCleanup.put(runtime.runtimeId(), runtime);
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private void initializeNewEditor(ServerPlayer editor, String mapId, RuntimeMap runtime) {
        try {
            editor.setGameMode(GameType.CREATIVE);
            MinecraftPlayerAdapter.teleport(editor, runtime.level(), runtime.definition().daySpawn());
            MapDefinition initial = runtime.definition();
            maps.create(editor, mapId, initial.worldTemplateId(), initial.playArea(), initial.daySpawn());
            runtimes.bind(editor.getUUID(), runtime);
        } catch (RuntimeException failure) {
            runtimes.remove(editor.getUUID(), runtime);
            try { maps.abandon(editor.getUUID()); }
            catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            try { discard(editor, runtime); }
            catch (RuntimeException cleanup) {
                deferredCleanup.put(runtime.runtimeId(), runtime);
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    public void save(ServerPlayer editor) {
        RuntimeMap runtime = runtimes.require(editor.getUUID());
        MapDefinition definition = maps.prepareSave(editor);
        revisionCommitter.commit(runtime, definition, () -> maps.commitSave(editor, definition));
        try {
            release(editor, runtime);
        } catch (RuntimeException cleanup) {
            runtimes.remove(editor.getUUID(), runtime);
            deferredCleanup.put(runtime.runtimeId(), runtime);
            net.methanium.veiled.Veiled.LOGGER.error("Map {} was saved, but editor runtime {} entered deferred cleanup",
                definition.id(), runtime.runtimeId(), cleanup);
            throw new IllegalStateException("Map was saved, but its editor runtime could not be released. The runtime was queued for cleanup.", cleanup);
        }
    }

    public void cancel(ServerPlayer editor) {
        RuntimeMap runtime = runtimes.get(editor.getUUID());
        if (runtime != null) release(editor, runtime);
        maps.cancel(editor);
    }

    public void deferDisconnected(UUID editorId) {
        RuntimeMap runtime = runtimes.remove(editorId);
        if (runtime == null) return;
        maps.abandonStaleSession(editorId);
        RuntimeMap existing = deferredCleanup.putIfAbsent(runtime.runtimeId(), runtime);
        if (existing != null && existing != runtime) {
            throw new IllegalStateException("Editor runtime cleanup collision: " + runtime.runtimeId());
        }
    }

    private boolean releaseDeferredIfEmpty(RuntimeMap runtime) {
        if (!runtime.level().players().isEmpty()) return false;
        try {
            worlds.release(runtime);
            deferredCleanup.remove(runtime.runtimeId(), runtime);
            return true;
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Could not release deferred editor runtime {}", runtime.runtimeId(), failure);
            return false;
        }
    }

    public int releaseEmptyDeferredCleanup() {
        int released = 0;
        for (RuntimeMap runtime : java.util.List.copyOf(deferredCleanup.values())) {
            if (releaseDeferredIfEmpty(runtime)) released++;
        }
        return released;
    }

    public boolean hasDeferredCleanup() {
        return !deferredCleanup.isEmpty();
    }

    public int retryDeferredCleanup() {
        int released = 0;
        RuntimeException failure = null;
        for (RuntimeMap runtime : java.util.List.copyOf(deferredCleanup.values())) {
            try {
                evacuateRuntime(runtime);
                worlds.release(runtime);
                deferredCleanup.remove(runtime.runtimeId(), runtime);
                released++;
            } catch (RuntimeException exception) {
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }
        if (failure != null) throw failure;
        return released;
    }

    public void shutdown() {
        RuntimeException failure = null;
        try { retryDeferredCleanup(); }
        catch (RuntimeException exception) { failure = exception; }
        for (var entry : runtimes.snapshot().entrySet()) {
            RuntimeMap runtime = entry.getValue();
            try {
                evacuateRuntime(runtime);
                worlds.release(runtime);
                runtimes.remove(entry.getKey(), runtime);
                maps.abandon(entry.getKey());
            } catch (RuntimeException exception) {
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }
        if (failure != null) throw failure;
    }

    private void evacuateRuntime(RuntimeMap runtime) {
        WorldLocation lobby = worlds.lobby();
        for (ServerPlayer player : java.util.List.copyOf(runtime.level().players())) {
            player.setGameMode(GameType.ADVENTURE);
            PlayerPersistenceAnchor.evacuate(player, lobby);
            saveLobbyPosition(player);
        }
    }

    private void release(ServerPlayer editor, RuntimeMap runtime) {
        editor.setGameMode(GameType.ADVENTURE);
        WorldLocation lobby = worlds.lobby();
        PlayerPersistenceAnchor.evacuate(editor, lobby);
        saveLobbyPosition(editor);
        worlds.release(runtime);
        runtimes.remove(editor.getUUID(), runtime);
    }

    private void discard(ServerPlayer editor, RuntimeMap runtime) {
        if (editor.level() == runtime.level()) {
            editor.setGameMode(GameType.ADVENTURE);
            WorldLocation lobby = worlds.lobby();
            PlayerPersistenceAnchor.evacuate(editor, lobby);
            saveLobbyPosition(editor);
        }
        worlds.release(runtime);
    }

    private void saveLobbyPosition(ServerPlayer player) {
        if (player.connection != null) {
            ((PlayerListDataAccess) worlds.lobby().level().getServer().getPlayerList())
                .veiled$playerDataStorage().save(player);
        }
    }

}

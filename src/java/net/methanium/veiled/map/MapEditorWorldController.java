package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.server.MinecraftPlayerAdapter;
import net.methanium.veiled.world.WorldHost;
import net.methanium.veiled.world.WorldLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class MapEditorWorldController {
    private final MapAdministrationService maps;
    private final MapRepository repository;
    private final WorldHost worlds;
    private final Map<UUID, RuntimeMap> runtimes = new HashMap<>();

    public MapEditorWorldController(MapAdministrationService maps, MapRepository repository, WorldHost worlds) {
        this.maps = maps;
        this.repository = repository;
        this.worlds = worlds;
    }

    public void open(ServerPlayer editor, String mapId) {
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
            runtimes.put(editor.getUUID(), runtime);
            editor.setGameMode(GameType.CREATIVE);
            MinecraftPlayerAdapter.teleport(editor, runtime.level(), definition.daySpawn());
        } catch (RuntimeException failure) {
            runtimes.remove(editor.getUUID(), runtime);
            try { maps.abandon(editor.getUUID()); }
            catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            try { discard(editor, runtime); }
            catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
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
        boolean published = false;
        try {
            worlds.publishEditorWorld(runtime, migrated);
            published = true;
            repository.save(migrated);
        } catch (RuntimeException failure) {
            if (published) {
                try {
                    worlds.discardPublishedRevision(migrated);
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        } finally {
            try {
                worlds.release(runtime);
            } catch (RuntimeException cleanup) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Legacy map migration completed but runtime cleanup failed for {}", mapId, cleanup);
            }
        }
    }

    public void create(ServerPlayer editor, String mapId, double radius) {
        initializeNewEditor(editor, mapId, worlds.createNewEditorWorld(mapId, editor.getUUID(), radius));
    }

    public void create(ServerPlayer editor, String mapId, double radius, net.methanium.veiled.world.WorldSource source) {
        initializeNewEditor(editor, mapId, worlds.createNewEditorWorldFrom(mapId, editor.getUUID(), radius, source));
    }

    private void initializeNewEditor(ServerPlayer editor, String mapId, RuntimeMap runtime) {
        try {
            editor.setGameMode(GameType.CREATIVE);
            MinecraftPlayerAdapter.teleport(editor, runtime.level(), runtime.definition().daySpawn());
            MapDefinition initial = runtime.definition();
            maps.create(editor, mapId, initial.worldTemplateId(), initial.playArea(), initial.daySpawn());
            runtimes.put(editor.getUUID(), runtime);
        } catch (RuntimeException failure) {
            maps.abandon(editor.getUUID());
            try { discard(editor, runtime); }
            catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public void save(ServerPlayer editor) {
        RuntimeMap runtime = requireRuntime(editor.getUUID());
        MapDefinition definition = maps.prepareSave(editor);
        boolean published = false;
        try {
            worlds.publishEditorWorld(runtime, definition);
            published = true;
            maps.commitSave(editor, definition);
        } catch (RuntimeException failure) {
            if (published) {
                try { worlds.discardPublishedRevision(definition); }
                catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
        try {
            release(editor, runtime);
        } catch (RuntimeException cleanup) {
            net.methanium.veiled.Veiled.LOGGER.error("Map {} was saved, but editor runtime {} could not be released",
                definition.id(), runtime.runtimeId(), cleanup);
            throw new IllegalStateException("Map was saved successfully, but its editor world could not be closed. Retry editor cleanup or restart the server.", cleanup);
        }
    }

    public void cancel(ServerPlayer editor) {
        RuntimeMap runtime = runtimes.get(editor.getUUID());
        maps.cancel(editor);
        if (runtime != null) release(editor, runtime);
    }

    public void close(ServerPlayer editor) {
        RuntimeMap runtime = runtimes.get(editor.getUUID());
        if (runtime == null) throw new IllegalStateException("No editor world is open");
        release(editor, runtime);
    }

    public void abandon(ServerPlayer editor) {
        RuntimeMap runtime = runtimes.get(editor.getUUID());
        if (runtime == null) return;
        discard(editor, runtime);
        runtimes.remove(editor.getUUID(), runtime);
    }

    public void shutdown() {
        RuntimeException failure = null;
        for (RuntimeMap runtime : java.util.List.copyOf(runtimes.values())) {
            try {
                WorldLocation lobby = worlds.lobby();
                for (ServerPlayer player : java.util.List.copyOf(runtime.level().players())) {
                    player.setGameMode(GameType.ADVENTURE);
                    MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
                }
                worlds.release(runtime);
            } catch (RuntimeException exception) {
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }
        runtimes.clear();
        if (failure != null) throw failure;
    }

    private void release(ServerPlayer editor, RuntimeMap runtime) {
        editor.setGameMode(GameType.ADVENTURE);
        WorldLocation lobby = worlds.lobby();
        MinecraftPlayerAdapter.teleport(editor, lobby.level(), lobby.position());
        worlds.release(runtime);
        runtimes.remove(editor.getUUID(), runtime);
    }

    private void discard(ServerPlayer editor, RuntimeMap runtime) {
        if (editor.level() == runtime.level()) {
            editor.setGameMode(GameType.ADVENTURE);
            WorldLocation lobby = worlds.lobby();
            MinecraftPlayerAdapter.teleport(editor, lobby.level(), lobby.position());
        }
        worlds.release(runtime);
    }

    private RuntimeMap requireRuntime(UUID editor) {
        RuntimeMap runtime = runtimes.get(editor);
        if (runtime == null) throw new IllegalStateException("No editor world is open");
        return runtime;
    }
}

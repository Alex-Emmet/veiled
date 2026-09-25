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
        RuntimeMap runtime = worlds.createEditorWorld(definition, editor.getUUID()).join();
        try {
            maps.edit(editor, mapId);
            runtimes.put(editor.getUUID(), runtime);
            editor.setGameMode(GameType.CREATIVE);
            MinecraftPlayerAdapter.teleport(editor, runtime.level(), definition.daySpawn());
        } catch (RuntimeException failure) {
            runtimes.remove(editor.getUUID(), runtime);
            maps.abandon(editor.getUUID());
            discard(editor, runtime);
            throw failure;
        }
    }

    public void create(ServerPlayer editor, String mapId, double radius) {
        RuntimeMap runtime = worlds.createNewEditorWorld(mapId, editor.getUUID()).join();
        try {
            MinecraftPlayerAdapter.teleport(editor, runtime.level(), runtime.definition().daySpawn());
            maps.create(editor, mapId, mapId, radius);
            runtimes.put(editor.getUUID(), runtime);
            editor.setGameMode(GameType.CREATIVE);
        } catch (RuntimeException failure) {
            maps.abandon(editor.getUUID());
            discard(editor, runtime);
            throw failure;
        }
    }

    public void save(ServerPlayer editor) {
        RuntimeMap runtime = requireRuntime(editor.getUUID());
        MapDraft draft = maps.draft(editor.getUUID());
        var report = maps.validateDraftReport(editor);
        if (!report.valid()) throw new IllegalArgumentException("Cannot save map: "
            + report.issues().stream().map(issue -> issue.message()).toList());
        MapDefinition definition = draft.build(draft.newMap() ? 1L : draft.baseRevision() + 1L);
        worlds.publishEditorWorld(runtime, definition).join();
        maps.save(editor);
        release(editor, runtime);
    }

    public void cancel(ServerPlayer editor) {
        RuntimeMap runtime = runtimes.get(editor.getUUID());
        maps.cancel(editor);
        if (runtime != null) release(editor, runtime);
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
                worlds.release(runtime).join();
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
        worlds.release(runtime).join();
        runtimes.remove(editor.getUUID(), runtime);
    }

    private void discard(ServerPlayer editor, RuntimeMap runtime) {
        if (editor.level() == runtime.level()) {
            editor.setGameMode(GameType.ADVENTURE);
            WorldLocation lobby = worlds.lobby();
            MinecraftPlayerAdapter.teleport(editor, lobby.level(), lobby.position());
        }
        worlds.release(runtime).join();
    }

    private RuntimeMap requireRuntime(UUID editor) {
        RuntimeMap runtime = runtimes.get(editor);
        if (runtime == null) throw new IllegalStateException("No editor world is open");
        return runtime;
    }
}

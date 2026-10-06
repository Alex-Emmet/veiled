package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.network.chat.Component;

import net.methanium.veiled.server.MinecraftPlayerAdapter;
import net.methanium.veiled.server.PlayerPersistenceAnchor;
import net.methanium.veiled.mixin.PlayerListDataAccess;
import net.methanium.veiled.world.WorldHost;
import net.methanium.veiled.world.WorldLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.methanium.veiled.server.ServerNextTickQueue;
import net.methanium.veiled.server.VeiledOperationException;

public final class MapEditorWorldController {
    public record EditorWorldDiagnostics(int pending, int active, int deferred) {}

    public EditorWorldDiagnostics diagnostics() {
        return new EditorWorldDiagnostics(pending.size(), runtimes.snapshot().size(), deferredCleanup.size());
    }
    private final MinecraftServer server;
    private final ServerNextTickQueue nextTick;
    private final MapAdministrationService maps;
    private final MapRepository repository;
    private final WorldHost worlds;
    private final MapRevisionCommitter revisionCommitter;
    private final EditorRuntimeRegistry runtimes;
    private final Map<String, RuntimeMap> deferredCleanup = new HashMap<>();
    private final Map<UUID, PendingEditor> pending = new HashMap<>();
    private final Map<UUID, PendingMapSave> pendingSaves = new HashMap<>();

    private static final class PendingMapSave {
        final MapSaveRequest request;
        final RuntimeMap runtime;
        final long startedTick;
        CompletableFuture<net.methanium.veiled.acoustic.AcousticTopology> compilation;
        CompletableFuture<Void> result;

        PendingMapSave(MapSaveRequest request, RuntimeMap runtime, long startedTick) {
            this.request = request;
            this.runtime = runtime;
            this.startedTick = startedTick;
        }
    }

    public boolean hasPendingSave(UUID editor) { return pendingSaves.containsKey(editor); }

    public java.util.List<String> saveDiagnostics() {
        return pendingSaves.values().stream().map(save -> {
            var request = save.request;
            var key = net.methanium.veiled.acoustic.AcousticCompilationKey.editor(save.runtime.runtimeId(),
                request.draftRevision(), request.worldRevision());
            var progress = worlds.editorAcousticProgress(key);
            return "map save=" + request.definition().id() + ", progress=" + progress.map(Object::toString).orElse("finishing");
        }).toList();
    }

    private static final class PendingEditor {
        final ServerPlayer editor;
        final String mapId;
        RuntimeMap runtime;
        final CompletableFuture<RuntimeMap> created;
        CompletableFuture<Void> ready;
        final java.util.function.Consumer<RuntimeMap> open;
        final boolean prepare;
        boolean cancelled;

        PendingEditor(ServerPlayer editor, String mapId, CompletableFuture<RuntimeMap> created,
                java.util.function.Consumer<RuntimeMap> open, boolean prepare) {
            this.editor = editor;
            this.mapId = mapId;
            this.created = created;
            this.open = open;
            this.prepare = prepare;
        }
    }

    public MapEditorWorldController(MinecraftServer server, ServerNextTickQueue nextTick,
            MapAdministrationService maps, MapRepository repository, WorldHost worlds,
            MapRevisionCommitter revisionCommitter, EditorRuntimeRegistry runtimes) {
        this.server = server;
        this.nextTick = nextTick;
        this.maps = maps;
        this.repository = repository;
        this.worlds = worlds;
        this.revisionCommitter = revisionCommitter;
        this.runtimes = runtimes;
    }

    public void open(ServerPlayer editor, String mapId) {
        requireNoPending(editor, mapId);
        maps.requireCanEdit(editor, mapId);
        MapDefinition definition = repository.requireEditable(mapId);
        if (MapDefinitionMigration.isLegacyWorldReference(definition)) {
            throw VeiledOperationException.translated("error.veiled.map.legacy_dimension_reference",
                mapId, definition.worldTemplateId());
        }
        if (worlds.templateState(definition) != net.methanium.veiled.world.WorldState.AVAILABLE) {
            throw VeiledOperationException.translated("error.veiled.map.missing_template",
                mapId, definition.worldTemplateId() + "@" + definition.revision());
        }
        queue(editor, mapId, worlds.createEditorWorldAsync(definition, editor.getUUID()),
            runtime -> openExistingEditor(editor, mapId, runtime, definition));
    }

    public void migrateLegacy(ServerPlayer administrator, String mapId) {
        MapDefinition legacy = repository.requireForMigration(mapId);
        if (!MapDefinitionMigration.isLegacyWorldReference(legacy)) {
            throw VeiledOperationException.translated("error.veiled.map.not_legacy_world");
        }
        requireNoPending(administrator, mapId);
        MapDefinition migrated = new MapDefinition(MapDefinition.CURRENT_SCHEMA, legacy.id(), legacy.displayName(),
            legacy.id(), legacy.playArea(), legacy.daySpawn(), legacy.playerSlots(), legacy.executionPositions(),
            legacy.gameDefaults() == null ? net.methanium.veiled.config.GameConfigs.standard() : legacy.gameDefaults(),
            Math.max(1L, legacy.revision() + 1L), legacy.meetingArea());
        queue(administrator, mapId, worlds.createMigrationWorldAsync(legacy, administrator.getUUID()),
            runtime -> {
                revisionCommitter.commitDraft(runtime, migrated, () -> repository.save(migrated));
                administrator.sendSystemMessage(Component.translatable("command.veiled.map.migrated", mapId));
            }, false);
    }

    public void create(ServerPlayer editor, String mapId, double radius) {
        requireNoPending(editor, mapId);
        maps.requireCanCreate(editor, mapId);
        queue(editor, mapId, worlds.createNewEditorWorldAsync(mapId, editor.getUUID(), radius),
            runtime -> initializeNewEditor(editor, mapId, runtime));
    }

    public void create(ServerPlayer editor, String mapId, double radius, net.methanium.veiled.world.WorldSource source) {
        requireNoPending(editor, mapId);
        maps.requireCanCreate(editor, mapId);
        queue(editor, mapId, worlds.createNewEditorWorldAsync(mapId, editor.getUUID(), radius, source),
            runtime -> initializeNewEditor(editor, mapId, runtime));
    }

    public void cloneMap(ServerPlayer editor, String sourceId, String targetId) {
        requireNoPending(editor, targetId);
        maps.requireCanCreate(editor, targetId);
        MapDefinition source = repository.require(sourceId);
        if (worlds.templateState(source) != net.methanium.veiled.world.WorldState.AVAILABLE) {
            throw VeiledOperationException.translated("error.veiled.map.source_template_unavailable");
        }
        queue(editor, targetId, worlds.createForkEditorWorldAsync(source, targetId, editor.getUUID()), runtime -> {
            MapDraft draft = MapDraft.fork(targetId, source);
            runtimes.bind(editor.getUUID(), runtime);
            try {
                maps.create(editor, draft);
            } catch (RuntimeException failure) {
                runtimes.remove(editor.getUUID(), runtime);
                throw failure;
            }
            editor.setGameMode(GameType.CREATIVE);
            MinecraftPlayerAdapter.teleport(editor, runtime.level(), draft.daySpawn());
        });
    }

    private static VerticalPlayBounds initialVerticalBounds(PositionRegion spawn, net.minecraft.server.level.ServerLevel level) {
        int floorY = net.minecraft.core.BlockPos.containing(spawn.x(), spawn.y() - 1.0, spawn.z()).getY();
        return new VerticalPlayBounds(Math.max(level.getMinY(), floorY - VerticalPlayBounds.DEFAULT_MARGIN),
            Math.min(level.getMaxY(), floorY + VerticalPlayBounds.DEFAULT_MARGIN));
    }

    private void initializeNewEditor(ServerPlayer editor, String mapId, RuntimeMap runtime) {
        PositionRegion spawn = worlds.finishNewEditorWorld(runtime);
        MapDefinition initial = runtime.definition();
        runtimes.bind(editor.getUUID(), runtime);
        try {
            maps.create(editor, mapId, initial.worldTemplateId(),
                new CircularPlayArea(spawn.x(), spawn.z(), initial.playArea().radius()),
                initialVerticalBounds(spawn, runtime.level()), spawn);
        } catch (RuntimeException failure) {
            runtimes.remove(editor.getUUID(), runtime);
            throw failure;
        }
        editor.setGameMode(GameType.CREATIVE);
        MinecraftPlayerAdapter.teleport(editor, runtime.level(), spawn);
    }

    private void openExistingEditor(ServerPlayer editor, String mapId,
            RuntimeMap runtime, MapDefinition definition) {
        UUID id = editor.getUUID();
        runtimes.bind(id, runtime);
        try {
            maps.edit(editor, mapId);
        } catch (RuntimeException failure) {
            runtimes.remove(id, runtime);
            throw failure;
        }
        editor.setGameMode(GameType.CREATIVE);
        PositionRegion spawn = definition.daySpawn();
        if (spawn == null) spawn = worlds.finishNewEditorWorld(runtime);
        MinecraftPlayerAdapter.teleport(editor, runtime.level(), spawn);
    }

    private void requireNoPending(ServerPlayer editor, String mapId) {
        if (pending.containsKey(editor.getUUID())) throw VeiledOperationException.translated("error.veiled.map.editor_world_loading");
        if (pending.values().stream().anyMatch(value -> value.mapId.equals(mapId))) {
            throw VeiledOperationException.translated("error.veiled.map.preparing_for_edit");
        }
    }

    private void queue(ServerPlayer editor, String mapId, CompletableFuture<RuntimeMap> created,
            java.util.function.Consumer<RuntimeMap> open) {
        queue(editor, mapId, created, open, true);
    }

    private void queue(ServerPlayer editor, String mapId, CompletableFuture<RuntimeMap> created,
            java.util.function.Consumer<RuntimeMap> open, boolean prepare) {
        PendingEditor work = new PendingEditor(editor, mapId, created, open, prepare);
        pending.put(editor.getUUID(), work);
        work.ready = created.thenCompose(runtime -> {
            work.runtime = runtime;
            CompletableFuture<Void> ready = new CompletableFuture<>();
            nextTick.schedule(server, () -> {
                if (work.cancelled) {
                    ready.complete(null);
                    return;
                }
                try {
                    if (!work.prepare) {
                        ready.complete(null);
                    } else worlds.prepareEditorWorld(runtime).whenComplete((ignored, failure) -> {
                        if (failure == null) ready.complete(null);
                        else ready.completeExceptionally(failure);
                    });
                } catch (RuntimeException failure) {
                    ready.completeExceptionally(failure);
                }
            });
            return ready;
        });
    }

    public void tick() {
        for (var save : java.util.List.copyOf(pendingSaves.values())) {
            if (server.getTickCount() - save.startedTick > worlds.preparationTimeouts().acousticTicks()) {
                save.result.completeExceptionally(VeiledOperationException.translated("error.veiled.map.acoustic_compilation_timeout"));
                worlds.cancelPreparation(save.runtime);
            }
        }
        for (PendingEditor work : java.util.List.copyOf(pending.values())) {
            if (work.ready == null) continue;
            if (!work.ready.isDone()) continue;
            pending.remove(work.editor.getUUID(), work);
            try {
                work.ready.getNow(null);
                if (!work.cancelled && work.editor.level().getServer().getPlayerList()
                        .getPlayer(work.editor.getUUID()) == work.editor) {
                    work.open.accept(work.runtime);
                    if (work.prepare) {
                        worlds.releasePreparation(work.runtime);
                        continue;
                    }
                }
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error("Could not prepare editor world for {}", work.mapId, failure);
                work.editor.sendSystemMessage(Component.translatable(
                    work.prepare ? "command.veiled.map.editor_open_failed" : "command.veiled.map.migration_failed",
                    String.valueOf(failure.getMessage())));
            }
            if (work.runtime == null) continue;
            runtimes.remove(work.editor.getUUID(), work.runtime);
            maps.abandonStaleSession(work.editor.getUUID());
            try { discard(work.editor, work.runtime); }
            catch (RuntimeException cleanup) {
                deferredCleanup.put(work.runtime.runtimeId(), work.runtime);
                net.methanium.veiled.Veiled.LOGGER.error("Could not discard editor runtime {}",
                    work.runtime.runtimeId(), cleanup);
            }
        }
    }

    public boolean hasPendingPreparation() { return !pending.isEmpty(); }
    public boolean hasRegisteredRuntimes() { return runtimes.hasAny(); }

    public boolean hasPendingPreparationForMap(String mapId) {
        return pending.values().stream().anyMatch(work -> work.mapId.equals(mapId));
    }

    public boolean hasPendingPreparation(UUID administrator) {
        return pending.containsKey(administrator);
    }

    public void save(ServerPlayer editor) {
        saveAndExitPrepared(editor, maps.prepareSave(editor));
    }

    public CompletableFuture<Void> checkpoint(ServerPlayer editor, MapDefinition definition) {
        return beginPublishedSave(editor, definition, false);
    }

    public void checkpointDraft(ServerPlayer editor, MapDefinition definition) {
        if (hasPendingSave(editor.getUUID())) throw VeiledOperationException.translated("error.veiled.map.save_in_progress");
        RuntimeMap runtime = runtimes.require(editor.getUUID());
        revisionCommitter.commitDraft(runtime, definition, () -> maps.commitDraftCheckpoint(editor, definition));
    }

    public CompletableFuture<Void> saveAndExitPrepared(ServerPlayer editor, MapDefinition definition) {
        return beginPublishedSave(editor, definition, true);
    }

    private CompletableFuture<Void> beginPublishedSave(ServerPlayer editor, MapDefinition definition, boolean exitAfterSave) {
        UUID id = editor.getUUID();
        if (hasPendingSave(id)) throw VeiledOperationException.translated("error.veiled.map.save_in_progress");
        RuntimeMap runtime = runtimes.require(id);
        var status = maps.status(id);
        long worldRevision = runtimes.worldRevision(id);
        var request = new MapSaveRequest(id, status.sessionId(), status.draftRevision(), worldRevision, definition, exitAfterSave);
        var save = new PendingMapSave(request, runtime, server.getTickCount());
        pendingSaves.put(id, save);
        try {
            save.compilation = worlds.compileEditorAcoustics(runtime, definition,
                net.methanium.veiled.acoustic.AcousticCompilationKey.editor(runtime.runtimeId(), status.draftRevision(), worldRevision));
            save.result = save.compilation.thenAcceptAsync(topology -> {
                if (pendingSaves.get(id) != save) throw VeiledOperationException.translated("error.veiled.map.save_cancelled");
                requireSaveStillCurrent(request);
                var report = new net.methanium.veiled.acoustic.AcousticMapValidator().validate(definition, topology);
                if (!report.valid()) throw VeiledOperationException.translatedSummary("error.veiled.map.publish_blocked",
                    blockingMessages(report));
                revisionCommitter.commitPublished(runtime, definition, topology, () -> {
                    if (exitAfterSave) maps.commitSave(editor, definition);
                    else maps.commitCheckpoint(editor, definition);
                });
                if (exitAfterSave && !evacuateAndReleaseOrDefer(editor, runtime, "Saved map " + definition.id())) {
                    throw VeiledOperationException.translated("error.veiled.map.runtime_release_failed");
                }
            }, server);
            save.result.whenComplete((ignored, failure) -> pendingSaves.remove(id, save));
            return save.result;
        } catch (RuntimeException failure) {
            pendingSaves.remove(id, save);
            throw failure;
        }
    }

    private static java.util.List<Component> blockingMessages(
            net.methanium.veiled.map.validation.ValidationReport report) {
        return report.issues().stream()
            .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR)
            .map(issue -> (Component) Component.translatable(issue.translationKey(), issue.arguments().toArray()))
            .toList();
    }

    private void requireSaveStillCurrent(MapSaveRequest request) {
        var current = maps.status(request.editor());
        if (current == null || !current.sessionId().equals(request.sessionId())) {
            throw VeiledOperationException.translated("error.veiled.map.session_changed_while_compiling");
        }
        if (current.draftRevision() != request.draftRevision()) {
            throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");
        }
        if (runtimes.worldRevision(request.editor()) != request.worldRevision()) {
            throw VeiledOperationException.translated("error.veiled.map.blocks_changed_save_again");
        }
    }

    private void cancelSave(UUID editorId) {
        var save = pendingSaves.remove(editorId);
        if (save == null) return;
        save.result.cancel(false);
        worlds.cancelPreparation(save.runtime);
    }

    public void cancel(ServerPlayer editor) {
        cancelSave(editor.getUUID());
        PendingEditor work = pending.get(editor.getUUID());
        if (work != null) {
            work.cancelled = true;
            return;
        }
        RuntimeMap runtime = runtimes.get(editor.getUUID());
        RuntimeException cleanupFailure = null;
        try {
            if (runtime != null) {
                try {
                    evacuateEditor(editor, runtime);
                } catch (RuntimeException failure) {
                    deferRuntimeWithoutRelease(runtime, editor.getUUID(), "Cancelled map edit", failure);
                    cleanupFailure = VeiledOperationException.translated(
                        "error.veiled.map.cleanup_cancelled_queued");
                    cleanupFailure.addSuppressed(failure);
                }

                if (cleanupFailure == null && !releaseOrDefer(runtime, editor.getUUID(), "Cancelled map edit")) {
                    cleanupFailure = VeiledOperationException.translated(
                        "error.veiled.map.runtime_queued_for_cleanup");
                }
            }
        } finally {
            maps.cancel(editor);
        }
        if (cleanupFailure != null) throw cleanupFailure;
    }

    public void deferDisconnected(UUID editorId) {
        cancelSave(editorId);
        PendingEditor work = pending.get(editorId);
        if (work != null) work.cancelled = true;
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
        for (UUID editorId : java.util.List.copyOf(pendingSaves.keySet())) cancelSave(editorId);
        for (PendingEditor work : java.util.List.copyOf(pending.values())) {
            work.cancelled = true;
            server.managedBlock(work.created::isDone);
            nextTick.runScheduled(server);
            server.managedBlock(work.ready::isDone);
        }
        tick();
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

    private void evacuateEditor(ServerPlayer editor, RuntimeMap runtime) {
        editor.setGameMode(GameType.ADVENTURE);
        WorldLocation lobby = worlds.lobby();
        PlayerPersistenceAnchor.evacuate(editor, lobby);
        saveLobbyPosition(editor);
    }

    private boolean evacuateAndReleaseOrDefer(
            ServerPlayer editor,
            RuntimeMap runtime,
            String operation) {
        evacuateEditor(editor, runtime);
        return releaseOrDefer(runtime, editor.getUUID(), operation);
    }

    boolean releaseOrDefer(
            RuntimeMap runtime,
            UUID editorId,
            String operation) {
        try {
            worlds.release(runtime);
            if (editorId != null) runtimes.remove(editorId, runtime);
            return true;
        } catch (RuntimeException failure) {
            if (editorId != null) runtimes.remove(editorId, runtime);
            deferredCleanup.put(runtime.runtimeId(), runtime);
            net.methanium.veiled.Veiled.LOGGER.error(
                "{} could not release runtime {}. Runtime entered deferred cleanup.",
                operation, runtime.runtimeId(), failure);
            return false;
        }
    }

    private void deferRuntimeWithoutRelease(RuntimeMap runtime, UUID editorId, String operation,
            RuntimeException failure) {
        if (editorId != null) runtimes.remove(editorId, runtime);
        RuntimeMap existing = deferredCleanup.putIfAbsent(runtime.runtimeId(), runtime);
        if (existing != null && existing != runtime) {
            failure.addSuppressed(new IllegalStateException(
                "Editor runtime cleanup collision: " + runtime.runtimeId()));
        }
        net.methanium.veiled.Veiled.LOGGER.error(
            "{} could not evacuate runtime {}. Runtime entered deferred cleanup.",
            operation, runtime.runtimeId(), failure);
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

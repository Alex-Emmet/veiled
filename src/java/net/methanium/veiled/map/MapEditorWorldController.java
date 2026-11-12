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
    private static final long DRAFT_CHECKPOINT_INTERVAL_TICKS = 6_000;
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
    private final PanoramaStore panoramas;
    private final Map<String, RuntimeMap> deferredCleanup = new HashMap<>();
    private final Map<UUID, PendingEditor> pending = new HashMap<>();
    private final Map<UUID, PendingMapSave> pendingSaves = new HashMap<>();
    private record CheckpointFingerprint(long documentRevision, long worldRevision) {}
    private final Map<UUID, CheckpointFingerprint> blockedCheckpoints = new HashMap<>();

    private static final class PendingMapSave {
        final MapSaveRequest request;
        final RuntimeMap runtime;
        CompletableFuture<net.methanium.veiled.acoustic.AcousticTopology> compilation;
        CompletableFuture<Void> result;

        PendingMapSave(MapSaveRequest request, RuntimeMap runtime) {
            this.request = request;
            this.runtime = runtime;
        }
    }

    public boolean hasPendingSave(UUID editor) {
        var workspace = maps.workspaceFor(editor);
        return workspace != null && pendingSaves.containsKey(workspace.id());
    }

    public java.util.List<String> saveDiagnostics() {
        return pendingSaves.values().stream().map(save -> {
            var request = save.request;
            var key = net.methanium.veiled.acoustic.AcousticCompilationKey.editor(save.runtime.runtimeId(),
                 request.documentRevision(), request.worldRevision());
            var progress = worlds.editorAcousticProgress(key);
            return "map save=" + request.definition().id() + ", stage=" + maps.workspace(request.workspaceId()).saveState()
                + ", document revision=" + request.documentRevision() + ", world revision=" + request.worldRevision()
                + ", elapsed ms=" + maps.workspace(request.workspaceId()).saveStageElapsedNanos() / 1_000_000
                + ", progress=" + progress.map(Object::toString).orElse("finishing");
        }).toList();
    }

    private static final class PendingEditor {
        final UUID id = UUID.randomUUID();
        final ServerPlayer editor;
        final String mapId;
        RuntimeMap runtime;
        final CompletableFuture<RuntimeMap> created;
        CompletableFuture<Void> ready;
        final java.util.function.Consumer<RuntimeMap> open;
        final boolean prepare;
        final Map<UUID, ServerPlayer> waiting = new java.util.LinkedHashMap<>();
        boolean cancelled;

        PendingEditor(ServerPlayer editor, String mapId, CompletableFuture<RuntimeMap> created,
                java.util.function.Consumer<RuntimeMap> open, boolean prepare) {
            this.editor = editor;
            this.mapId = mapId;
            this.created = created;
            this.open = open;
            this.prepare = prepare;
            waiting.put(editor.getUUID(), editor);
        }
    }

    public MapEditorWorldController(MinecraftServer server, ServerNextTickQueue nextTick,
            MapAdministrationService maps, MapRepository repository, WorldHost worlds,
            MapRevisionCommitter revisionCommitter, EditorRuntimeRegistry runtimes) {
        this(server, nextTick, maps, repository, worlds, revisionCommitter, runtimes, null);
    }

    public MapEditorWorldController(MinecraftServer server, ServerNextTickQueue nextTick,
            MapAdministrationService maps, MapRepository repository, WorldHost worlds,
            MapRevisionCommitter revisionCommitter, EditorRuntimeRegistry runtimes, PanoramaStore panoramas) {
        this.server = server;
        this.nextTick = nextTick;
        this.maps = maps;
        this.repository = repository;
        this.worlds = worlds;
        this.revisionCommitter = revisionCommitter;
        this.runtimes = runtimes;
        this.panoramas = panoramas;
    }

    public void open(ServerPlayer editor, String mapId) {
        if (hasPendingPreparation(editor.getUUID())) throw VeiledOperationException.translated("error.veiled.map.editor_world_loading");
        maps.requireCanEdit(editor, mapId);
        var workspace = maps.workspace(mapId);
        if (workspace != null && workspace.state() != MapEditorWorkspace.State.LOADING) {
            workspace.requireEditable();
            openExistingEditor(editor, mapId, workspace.runtime(), workspace.document().draft().build());
            return;
        }
        var loading = pending.values().stream().filter(work -> work.mapId.equals(mapId) && work.prepare).findFirst();
        if (loading.isPresent()) {
            if (loading.get().cancelled) throw VeiledOperationException.translated("error.veiled.map.preparing_for_edit");
            loading.get().waiting.put(editor.getUUID(), editor);
            return;
        }
        MapDefinition definition = repository.requireEditable(mapId);
        if (MapDefinitionMigration.isLegacyWorldReference(definition)) {
            throw VeiledOperationException.translated("error.veiled.map.legacy_dimension_reference",
                mapId, definition.worldTemplateId());
        }
        if (worlds.templateState(definition, net.methanium.veiled.world.WorldPurpose.EDIT) != net.methanium.veiled.world.WorldState.AVAILABLE) {
            throw VeiledOperationException.translated("error.veiled.map.missing_template",
                mapId, definition.worldTemplateId() + "@" + definition.artifactRevision());
        }
        workspace = maps.reserveWorkspace(definition);
        try {
            queue(editor, mapId, worlds.createEditorWorldAsync(definition, workspace.id()),
                runtime -> openExistingEditor(editor, mapId, runtime, definition));
        } catch (RuntimeException failure) {
            maps.forgetIdleWorkspace(workspace);
            throw failure;
        }
    }

    public void migrateLegacy(ServerPlayer administrator, String mapId) {
        MapDefinition legacy = repository.requireForMigration(mapId);
        if (!MapDefinitionMigration.isLegacyWorldReference(legacy)) {
            throw VeiledOperationException.translated("error.veiled.map.not_legacy_world");
        }
        requireNoPending(administrator, mapId);
        MapDefinition migrated = new MapDefinition(MapDefinition.CURRENT_SCHEMA, legacy.id(), legacy.displayName(),
            legacy.id(), legacy.playArea(), legacy.verticalBounds() == null ? VerticalPlayBounds.aroundPositions(
                legacy.daySpawn(), legacy.meetingArea(), legacy.playerSlots(), legacy.executionPositions()) : legacy.verticalBounds(),
            legacy.daySpawn(), legacy.playerSlots(), legacy.executionPositions(),
            legacy.gameDefaults() == null ? net.methanium.veiled.config.GameConfigs.standard() : legacy.gameDefaults(),
            Math.max(1L, legacy.revision() + 1L), legacy.meetingArea(), legacy.cartography(),
            Math.max(1L, legacy.revision() + 1L), legacy.kind(), legacy.spatial(), legacy.panorama());
        queue(administrator, mapId, worlds.createMigrationWorldAsync(legacy, administrator.getUUID()),
            runtime -> {
                revisionCommitter.commitDraft(runtime, migrated, () -> repository.save(migrated));
                administrator.sendSystemMessage(Component.translatable("command.veiled.map.migrated", mapId));
            }, false);
    }

    public void create(ServerPlayer editor, String mapId, double radius) {
        requireNoPending(editor, mapId);
        maps.requireCanCreate(editor, mapId);
        UUID workspaceId = UUID.randomUUID();
        queue(editor, mapId, worlds.createNewEditorWorldAsync(mapId, workspaceId, radius),
            runtime -> initializeNewEditor(editor, mapId, runtime, workspaceId));
    }
    public void createLobby(ServerPlayer editor, String mapId, double radius) {
        requireNoPending(editor, mapId);
        maps.requireCanCreate(editor, mapId);
        UUID workspaceId = UUID.randomUUID();
        var source = new net.methanium.veiled.world.WorldSource.ExistingLevel(worlds.recoveryLocation().level().dimension().identifier().toString());
        queue(editor, mapId, worlds.createNewEditorWorldAsync(mapId, workspaceId, radius, source),
            runtime -> initializeNewEditor(editor, mapId, runtime, workspaceId, MapKind.LOBBY));
    }

    public void create(ServerPlayer editor, String mapId, double radius, net.methanium.veiled.world.WorldSource source) {
        requireNoPending(editor, mapId);
        maps.requireCanCreate(editor, mapId);
        UUID workspaceId = UUID.randomUUID();
        queue(editor, mapId, worlds.createNewEditorWorldAsync(mapId, workspaceId, radius, source),
            runtime -> initializeNewEditor(editor, mapId, runtime, workspaceId));
    }

    public void cloneMap(ServerPlayer editor, String sourceId, String targetId) {
        requireNoPending(editor, targetId);
        maps.requireCanCreate(editor, targetId);
        MapDefinition source = repository.require(sourceId);
        if (worlds.templateState(source, net.methanium.veiled.world.WorldPurpose.EDIT) != net.methanium.veiled.world.WorldState.AVAILABLE) {
            throw VeiledOperationException.translated("error.veiled.map.source_template_unavailable");
        }
        UUID workspaceId = UUID.randomUUID();
        queue(editor, targetId, worlds.createForkEditorWorldAsync(source, targetId, workspaceId), runtime -> {
            MapDraft draft = MapDraft.fork(targetId, source);
            runtimes.bind(editor.getUUID(), runtime, workspaceId);
            try {
                maps.create(editor, draft);
            } catch (RuntimeException failure) {
                runtimes.remove(editor.getUUID(), runtime);
                throw failure;
            }
            editor.setGameMode(GameType.CREATIVE);
            worlds.leaveScene(editor);
            MinecraftPlayerAdapter.teleport(editor, runtime.level(), draft.daySpawn());
        });
    }

    private static VerticalPlayBounds initialVerticalBounds(PositionRegion spawn, net.minecraft.server.level.ServerLevel level) {
        int floorY = net.minecraft.core.BlockPos.containing(spawn.x(), spawn.y() - 1.0, spawn.z()).getY();
        return new VerticalPlayBounds(Math.max(level.getMinY(), floorY - VerticalPlayBounds.DEFAULT_MARGIN),
            Math.min(level.getMaxY(), floorY + VerticalPlayBounds.DEFAULT_MARGIN));
    }

    private void initializeNewEditor(ServerPlayer editor, String mapId, RuntimeMap runtime, UUID workspaceId) {
        initializeNewEditor(editor, mapId, runtime, workspaceId, MapKind.MATCH);
    }
    private void initializeNewEditor(ServerPlayer editor, String mapId, RuntimeMap runtime, UUID workspaceId, MapKind kind) {
        PositionRegion spawn = worlds.finishNewEditorWorld(runtime);
        MapDefinition initial = runtime.definition();
        runtimes.bind(editor.getUUID(), runtime, workspaceId);
        try {
            var area = initial.playArea().translated(spawn.x() - initial.playArea().centerX(), spawn.z() - initial.playArea().centerZ());
            var draft = kind == MapKind.LOBBY ? MapDraft.lobby(mapId, mapId, initial.worldTemplateId(), area, spawn)
                : new MapDraft(mapId, mapId, initial.worldTemplateId(), area, spawn);
            draft.setVerticalBounds(initialVerticalBounds(spawn, runtime.level()));
            maps.create(editor, draft);
        } catch (RuntimeException failure) {
            runtimes.remove(editor.getUUID(), runtime);
            throw failure;
        }
        editor.setGameMode(GameType.CREATIVE);
        worlds.leaveScene(editor);
        MinecraftPlayerAdapter.teleport(editor, runtime.level(), spawn);
    }

    private void openExistingEditor(ServerPlayer editor, String mapId,
            RuntimeMap runtime, MapDefinition definition) {
        UUID id = editor.getUUID();
        var workspace = maps.workspace(mapId);
        if (workspace == null) runtimes.bind(id, runtime);
        else runtimes.bind(id, runtime, workspace.id());
        try {
            maps.edit(editor, mapId);
        } catch (RuntimeException failure) {
            runtimes.remove(id, runtime);
            throw failure;
        }
        editor.setGameMode(GameType.CREATIVE);
        PositionRegion spawn = definition.daySpawn();
        if (spawn == null) spawn = worlds.finishNewEditorWorld(runtime);
        worlds.leaveScene(editor);
        MinecraftPlayerAdapter.teleport(editor, runtime.level(), spawn);
    }

    private void requireNoPending(ServerPlayer editor, String mapId) {
        if (hasPendingPreparation(editor.getUUID())) throw VeiledOperationException.translated("error.veiled.map.editor_world_loading");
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
        pending.put(work.id, work);
        work.ready = created.thenCompose(runtime -> {
            work.runtime = runtime;
            CompletableFuture<Void> ready = new CompletableFuture<>();
            nextTick.schedule(server, ServerNextTickQueue.Kind.EDITOR_PREPARATION, () -> {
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
        if (server.getTickCount() % DRAFT_CHECKPOINT_INTERVAL_TICKS == 0) checkpointDirtyWorkspaces();
        for (var save : java.util.List.copyOf(pendingSaves.values())) {
            if (save.compilation != null && !save.compilation.isDone()) {
                var workspace = maps.workspace(save.request.workspaceId());
                var key = net.methanium.veiled.acoustic.AcousticCompilationKey.publication(save.runtime.runtimeId(),
                    save.request.documentRevision(), save.request.worldRevision());
                worlds.editorAcousticProgress(key).ifPresent(progress -> workspace.saveStage(switch (progress.stage()) {
                    case LOADING_CHUNKS -> EditorSaveState.PREPARING;
                    case BUILDING_ROOMS -> EditorSaveState.COMPILING;
                    default -> EditorSaveState.CAPTURING;
                }));
                long timeoutMillis = workspace.saveState() == EditorSaveState.PREPARING
                    ? worlds.preparationTimeouts().chunkLoadMillis() : worlds.preparationTimeouts().acousticMillis();
                if (workspace.saveStageElapsedNanos() > java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(timeoutMillis)) {
                    save.compilation.completeExceptionally(VeiledOperationException.translated("error.veiled.map.acoustic_compilation_timeout"));
                    worlds.cancelPreparation(save.runtime);
                }
            }
        }
        for (PendingEditor work : java.util.List.copyOf(pending.values())) {
            if (work.ready == null) continue;
            if (!work.ready.isDone()) continue;
            pending.remove(work.id, work);
            try {
                work.ready.getNow(null);
                var connected = work.waiting.values().stream().filter(player ->
                    server.getPlayerList().getPlayer(player.getUUID()) == player).toList();
                if (!work.cancelled && !connected.isEmpty()) {
                    if (repository.getEditable(work.mapId) != null && work.prepare) {
                        for (var editor : connected) {
                            try { openExistingEditor(editor, work.mapId, work.runtime, repository.requireEditable(work.mapId)); }
                            catch (RuntimeException failure) {
                                runtimes.remove(editor.getUUID(), work.runtime);
                                maps.abandonStaleSession(editor.getUUID());
                                net.methanium.veiled.network.VeiledNetworking.sendFailure(editor, "prepare_editor",
                                    new net.methanium.veiled.server.diagnostic.OperationContext("error.veiled.operation.prepare_editor",
                                        java.util.List.of(work.mapId)), failure);
                            }
                        }
                    } else work.open.accept(work.runtime);
                    if (work.prepare && runtimes.snapshot().containsValue(work.runtime)) {
                        worlds.releasePreparation(work.runtime);
                        continue;
                    }
                }
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error("Could not prepare editor world for {}", work.mapId, failure);
                for (var editor : work.waiting.values()) {
                    if (server.getPlayerList().getPlayer(editor.getUUID()) == editor)
                        net.methanium.veiled.network.VeiledNetworking.sendFailure(editor, "prepare_editor",
                            new net.methanium.veiled.server.diagnostic.OperationContext("error.veiled.operation.prepare_editor",
                                java.util.List.of(work.mapId)), failure);
                }
            }
            if (work.runtime != null && runtimes.snapshot().containsValue(work.runtime)) continue;
            var abandoned = maps.workspace(work.mapId);
            if (abandoned != null && abandoned.participants().isEmpty()) maps.forgetIdleWorkspace(abandoned);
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

    private void checkpointDirtyWorkspaces() {
        var checked = new java.util.HashSet<UUID>();
        for (RuntimeMap runtime : runtimes.snapshot().values()) {
            UUID workspaceId = runtimes.workspaceId(runtime);
            if (!checked.add(workspaceId) || pendingSaves.containsKey(workspaceId)) continue;
            MapEditorWorkspace workspace;
            try { workspace = maps.workspace(workspaceId); }
            catch (RuntimeException missing) { continue; }
            if (workspace.state() != MapEditorWorkspace.State.READY) continue;
            var participant = workspace.participants().stream()
                .map(session -> server.getPlayerList().getPlayer(session.administrator()))
                .filter(java.util.Objects::nonNull)
                .filter(player -> player.level() == runtime.level())
                .findFirst().orElse(null);
            if (participant == null) continue;
            var status = maps.status(participant.getUUID());
            if (status == null || !status.dirty()) continue;
            try {
                MapDefinition definition = maps.prepareDraftSave(participant);
                checkpointDraft(participant, definition).whenComplete((ignored, failure) -> {
                    if (failure == null) blockedCheckpoints.remove(workspaceId);
                });
            } catch (RuntimeException failure) {
                var fingerprint = new CheckpointFingerprint(status.draftRevision(), runtimes.worldRevision(runtime));
                if (!fingerprint.equals(blockedCheckpoints.put(workspaceId, fingerprint))) {
                    net.methanium.veiled.Veiled.LOGGER.warn(
                        "Automatic draft checkpoint was blocked for map {}", workspace.mapId(), failure);
                }
            }
        }
    }

    public boolean hasPendingPreparation() { return !pending.isEmpty(); }
    public boolean hasRegisteredRuntimes() { return runtimes.hasAny(); }

    public boolean hasPendingPreparationForMap(String mapId) {
        return pending.values().stream().anyMatch(work -> work.mapId.equals(mapId));
    }

    public boolean hasPendingPreparation(UUID administrator) {
        return pending.values().stream().anyMatch(work -> work.waiting.containsKey(administrator));
    }

    public void save(ServerPlayer editor) {
        saveAndExitPrepared(editor, maps.prepareSave(editor));
    }

    public CompletableFuture<Void> checkpoint(ServerPlayer editor, MapDefinition definition) {
        return beginSave(editor, definition, MapSaveTransaction.SaveKind.PUBLISHED, false);
    }

    public CompletableFuture<Void> checkpointDraft(ServerPlayer editor, MapDefinition definition) {
        return beginSave(editor, definition, MapSaveTransaction.SaveKind.DRAFT, false);
    }

    public CompletableFuture<Void> checkpointDraftAndExit(ServerPlayer editor, MapDefinition definition) {
        return beginSave(editor, definition, MapSaveTransaction.SaveKind.DRAFT, true);
    }

    public CompletableFuture<Void> saveAndExitPrepared(ServerPlayer editor, MapDefinition definition) {
        return beginSave(editor, definition, MapSaveTransaction.SaveKind.PUBLISHED, true);
    }

    private CompletableFuture<Void> beginSave(ServerPlayer editor, MapDefinition proposed, MapSaveTransaction.SaveKind kind, boolean exitAfterSave) {
        long publicationStarted = System.nanoTime();
        var workspace = maps.workspaceFor(editor.getUUID());
        workspace.beginSave();
        maps.publishWorkspaceChanged(workspace);
        UUID id = workspace.id();
        RuntimeMap runtime = workspace.runtime();
        var status = maps.status(editor.getUUID());
        long worldRevision = runtimes.worldRevision(runtime);
        var previous = repository.getEditable(proposed.id());
        var published = repository.get(proposed.id());
        boolean metadataOnly = workspace.document().persisted() && previous != null
            && previous.revision() == workspace.document().baseMapRevision()
            && proposed.revision() > previous.revision()
            && !workspace.hasWorldChanges(worldRevision) && proposed.sameGeometryAs(previous)
            && (kind == MapSaveTransaction.SaveKind.DRAFT || published != null
                && previous.artifactRevision() == published.artifactRevision()
                && proposed.sameGeometryAs(published) && worlds.hasCompiledAcoustics(published));
        var definition = proposed.withArtifactRevision(metadataOnly ? previous.artifactRevision() : proposed.revision());
        var request = new MapSaveRequest(id, editor.getUUID(), status.draftRevision(), worldRevision, definition,
            kind, exitAfterSave);
        var save = new PendingMapSave(request, runtime);
        pendingSaves.put(id, save);
        try {
            workspace.saveStage(metadataOnly ? EditorSaveState.COMMITTING : EditorSaveState.CAPTURING);
            save.compilation = metadataOnly || kind == MapSaveTransaction.SaveKind.DRAFT ? CompletableFuture.completedFuture(null)
                : worlds.compileEditorAcoustics(runtime, definition,
                    net.methanium.veiled.acoustic.AcousticCompilationKey.publication(runtime.runtimeId(), status.draftRevision(), worldRevision));
            save.result = save.compilation.thenCompose(topology -> worlds.submitArtifact(
                net.methanium.veiled.debug.performance.PerformanceStage.DEFERRED_CLEANUP, () -> {
                    if (definition.panorama() != null) {
                        if (panoramas == null) throw new java.io.IOException("Panorama storage is unavailable");
                        panoramas.require(definition.panorama().contentDigest());
                    }
                    return topology;
                })).thenComposeAsync(topology -> {
                if (pendingSaves.get(id) != save) throw VeiledOperationException.translated("error.veiled.map.save_cancelled");
                requireSaveStillCurrent(request);
                if (kind == MapSaveTransaction.SaveKind.PUBLISHED && !metadataOnly) {
                    long start = System.nanoTime();
                    var report = new net.methanium.veiled.acoustic.AcousticMapValidator().validate(definition, topology);
                    if (!report.valid()) throw new net.methanium.veiled.map.validation.MapCompilationException(report.issues());
                    workspace.clearCompilationIssues();
                    net.methanium.veiled.Veiled.LOGGER.info("Map {} validation completed in {} ms", definition.id(), (System.nanoTime() - start) / 1_000_000.0);
                }
                if (!metadataOnly) workspace.saveStage(EditorSaveState.FLUSHING);
                Runnable commit = () -> {
                    workspace.saveStage(EditorSaveState.COMMITTING);
                    requireSaveStillCurrent(request);
                    maps.commitCheckpoint(workspace.id(), definition, kind == MapSaveTransaction.SaveKind.DRAFT);
                };
                var result = metadataOnly ? revisionCommitter.commitMetadataAsync(definition, kind, commit)
                    : kind == MapSaveTransaction.SaveKind.PUBLISHED
                    ? revisionCommitter.commitPublishedAsync(runtime, definition, topology, commit)
                    : revisionCommitter.commitDraftAsync(runtime, definition, commit);
                if (!metadataOnly) workspace.saveStage(EditorSaveState.COPYING);
                return result;
            }, server);
            save.result = save.result.whenCompleteAsync((ignored, failure) -> {
                if (kind == MapSaveTransaction.SaveKind.PUBLISHED) {
                    if (failure == null) workspace.clearCompilationIssues();
                    else if (net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure)
                            instanceof net.methanium.veiled.map.validation.MapCompilationException compilation) {
                        workspace.recordCompilationIssues(request.documentRevision(), request.worldRevision(), compilation.issues());
                    }
                    long elapsed = System.nanoTime() - publicationStarted;
                    net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
                        net.methanium.veiled.debug.performance.PerformanceStage.MAP_PUBLICATION, elapsed);
                    if (failure == null) net.methanium.veiled.debug.performance.PerformanceRegistry.shared.publicationCommitted(
                        definition.id(), definition.revision(), elapsed);
                }
                pendingSaves.remove(id, save);
                if (failure != null && definition.equals(repository.getEditable(definition.id())))
                    workspace.markSaved(definition.revision(), runtimes.worldRevision(runtime));
                if (failure != null) workspace.saveStage(EditorSaveState.FAILED);
                workspace.endSave();
                maps.publishWorkspaceChanged(workspace);
                if (workspace.participants().isEmpty()) {
                    maps.forgetIdleWorkspace(workspace);
                    deferredCleanup.put(runtime.runtimeId(), runtime);
                    return;
                }
                var attachment = maps.status(editor.getUUID());
                if (failure == null && exitAfterSave && attachment != null
                        && attachment.sessionId().equals(status.sessionId())
                        && server.getPlayerList().getPlayer(editor.getUUID()) == editor) {
                    try { cancel(editor); }
                    catch (RuntimeException cleanup) {
                        var committed = VeiledOperationException.translated("error.veiled.map.checkpoint_committed_cleanup_failed");
                        committed.addSuppressed(cleanup);
                        throw committed;
                    }
                }
            }, server);
            return save.result;
        } catch (RuntimeException failure) {
            pendingSaves.remove(id, save);
            if (net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure)
                    instanceof net.methanium.veiled.map.validation.MapCompilationException compilation) {
                workspace.recordCompilationIssues(request.documentRevision(), request.worldRevision(), compilation.issues());
            }
            workspace.endSave();
            maps.publishWorkspaceChanged(workspace);
            throw failure;
        }
    }

    private void requireSaveStillCurrent(MapSaveRequest request) {
        var workspace = maps.workspace(request.workspaceId());
        if (workspace.document().draftRevision() != request.documentRevision()) {
            throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");
        }
        if (runtimes.worldRevision(workspace.runtime()) != request.worldRevision()) {
            throw VeiledOperationException.translated("error.veiled.map.blocks_changed_save_again");
        }
    }

    public void cancel(ServerPlayer editor) {
        var workspace = maps.workspaceFor(editor.getUUID());
        if (workspace != null && workspace.state() == MapEditorWorkspace.State.SAVING) workspace.requireEditable();
        PendingEditor work = pending.values().stream().filter(value -> value.waiting.containsKey(editor.getUUID())).findFirst().orElse(null);
        if (work != null) {
            work.waiting.remove(editor.getUUID());
            if (work.waiting.isEmpty()) work.cancelled = true;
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
        PendingEditor work = pending.values().stream().filter(value -> value.waiting.containsKey(editorId)).findFirst().orElse(null);
        if (work != null) {
            work.waiting.remove(editorId);
            if (work.waiting.isEmpty()) work.cancelled = true;
        }
        RuntimeMap runtime = runtimes.remove(editorId);
        if (runtime == null) return;
        maps.abandonStaleSession(editorId);
        if (runtimes.snapshot().containsValue(runtime) || saving(runtime)) return;
        RuntimeMap existing = deferredCleanup.putIfAbsent(runtime.runtimeId(), runtime);
        if (existing != null && existing != runtime) {
            throw new IllegalStateException("Editor runtime cleanup collision: " + runtime.runtimeId());
        }
    }

    private boolean releaseDeferredIfEmpty(RuntimeMap runtime) {
        if (runtimes.snapshot().containsValue(runtime) || saving(runtime)) return false;
        if (!runtime.level().players().isEmpty()) return false;
        try {
            worlds.release(runtime);
            runtimes.released(runtime);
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
            if (runtimes.snapshot().containsValue(runtime) || saving(runtime)) continue;
            try {
                evacuateRuntime(runtime);
                worlds.release(runtime);
                runtimes.released(runtime);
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
        for (var entry : runtimes.snapshot().entrySet()) {
            var status = maps.status(entry.getKey());
            if (status != null && status.dirty()) {
                net.methanium.veiled.Veiled.LOGGER.warn("Editor {} has unsaved changes in map {}",
                    entry.getKey(), status.definition().id());
            }
        }
        checkpointDirtyWorkspaces();
        // Publication owns a stable filesystem reader. Drain it before unloading its runtime.
        for (var save : java.util.List.copyOf(pendingSaves.values())) {
            if (save.compilation != null && !save.compilation.isDone()) {
                worlds.cancelPreparation(save.runtime);
                save.compilation.cancel(false);
            }
            server.managedBlock(save.result::isDone);
        }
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
        for (RuntimeMap runtime : java.util.Set.copyOf(runtimes.snapshot().values())) {
            try {
                evacuateRuntime(runtime);
                for (var entry : runtimes.snapshot().entrySet()) {
                    if (entry.getValue() != runtime) continue;
                    runtimes.remove(entry.getKey(), runtime);
                    maps.abandon(entry.getKey());
                }
                if (!releaseOrDefer(runtime, null, "Editor shutdown"))
                    throw VeiledOperationException.translated("error.veiled.map.runtime_queued_for_cleanup");
            } catch (RuntimeException exception) {
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }
        if (failure != null) throw failure;
    }

    private void evacuateRuntime(RuntimeMap runtime) {
        for (ServerPlayer player : java.util.List.copyOf(runtime.level().players())) {
            player.setGameMode(GameType.ADVENTURE);
            worlds.enterLobby(player);
            saveLobbyPosition(player);
        }
    }

    private void evacuateEditor(ServerPlayer editor, RuntimeMap runtime) {
        editor.setGameMode(GameType.ADVENTURE);
        worlds.enterLobby(editor);
        saveLobbyPosition(editor);
    }

    boolean releaseOrDefer(
            RuntimeMap runtime,
            UUID editorId,
            String operation) {
        if (editorId != null) runtimes.remove(editorId, runtime);
        if (runtimes.snapshot().containsValue(runtime) || saving(runtime)) return true;
        try {
            worlds.release(runtime);
            runtimes.released(runtime);
            return true;
        } catch (RuntimeException failure) {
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
        if (runtimes.snapshot().containsValue(runtime) || saving(runtime)) return;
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
            worlds.enterLobby(editor);
            saveLobbyPosition(editor);
        }
        worlds.release(runtime);
        runtimes.released(runtime);
    }

    private void saveLobbyPosition(ServerPlayer player) {
        if (player.connection != null) {
            ((PlayerListDataAccess) server.getPlayerList())
                .veiled$playerDataStorage().save(player);
        }
    }

    private boolean saving(RuntimeMap runtime) {
        return pendingSaves.values().stream().anyMatch(save -> save.runtime == runtime);
    }

}

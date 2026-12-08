package net.methanium.veiled.map.runtime;

import net.methanium.veiled.server.lifecycle.ShutdownDeadline;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapCreationAdmission;
import net.methanium.veiled.map.persistence.MapDefinitionMigration;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;
import net.methanium.veiled.map.persistence.PanoramaStore;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.WorldSource;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.network.chat.Component;

import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.infrastructure.world.api.EditorWorlds;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.methanium.veiled.server.runtime.ServerNextTickQueue;
import net.methanium.veiled.server.runtime.VeiledOperationException;

public final class MapEditorWorldController {
    public record EditorWorldDiagnostics(int pending, int active, int deferred) {}

    public EditorWorldDiagnostics diagnostics() {
        return new EditorWorldDiagnostics(pending.size(), runtimes.snapshot().size(), cleanup.deferredCount());
    }
    private final MinecraftServer server;
    private final ServerNextTickQueue nextTick;
    private final MapAdministrationService maps;
    private final MapRepository repository;
    private final EditorWorlds worlds;
    private final MapRevisionCommitter revisionCommitter;
    private final EditorRuntimeRegistry runtimes;
    private final Map<UUID, PendingEditor> pending = new HashMap<>();
    private final EditorRuntimeCleanup cleanup;
    private final EditorCheckpointPublication checkpoints;
    private final int maxWorkspaces;
    private final MapCreationAdmission creationAdmission;
    private final java.util.concurrent.Executor serverTasks;
    private boolean closing;

    private static final class PendingEditor {
        final UUID id = UUID.randomUUID();
        final ServerPlayer editor;
        final String mapId;
        RuntimeMap runtime;
        RuntimeCreation creation;
        CompletableFuture<Void> ready;
        Consumer<RuntimeMap> open;
        final boolean prepare;
        final Map<UUID, ServerPlayer> waiting = new java.util.LinkedHashMap<>();
        boolean cancelled;
        net.methanium.veiled.map.persistence.CanonicalMapFork fork;
        MapStorageCoordinator.Reservation target;
        CompletableFuture<Void> admission;

        PendingEditor(ServerPlayer editor, String mapId,
                Consumer<RuntimeMap> open, boolean prepare) {
            this.editor = editor;
            this.mapId = mapId;
            this.open = open;
            this.prepare = prepare;
            waiting.put(editor.getUUID(), editor);
        }
    }

    public MapEditorWorldController(MinecraftServer server, ServerNextTickQueue nextTick,
            MapAdministrationService maps, MapRepository repository, EditorWorlds worlds,
            MapRevisionCommitter revisionCommitter, EditorRuntimeRegistry runtimes) {
        this(server, nextTick, maps, repository, worlds, revisionCommitter, runtimes, null);
    }

    public MapEditorWorldController(MinecraftServer server, ServerNextTickQueue nextTick,
            MapAdministrationService maps, MapRepository repository, EditorWorlds worlds,
            MapRevisionCommitter revisionCommitter, EditorRuntimeRegistry runtimes, PanoramaStore panoramas) {
        this(server, nextTick, maps, repository, worlds, revisionCommitter, runtimes, panoramas,
            net.methanium.veiled.infrastructure.world.preparation.PreparationLimits.DEFAULT.maxEditorWorkspaces(), null);
    }

    public MapEditorWorldController(MinecraftServer server, ServerNextTickQueue nextTick,
            MapAdministrationService maps, MapRepository repository, EditorWorlds worlds,
            MapRevisionCommitter revisionCommitter, EditorRuntimeRegistry runtimes, PanoramaStore panoramas, int maxWorkspaces,
            MapCreationAdmission creationAdmission) {
        this.server = server;
        this.nextTick = nextTick;
        this.maps = maps;
        this.repository = repository;
        this.worlds = worlds;
        this.revisionCommitter = revisionCommitter;
        this.runtimes = runtimes;
        this.serverTasks = ServerThreadExecutor.duringShutdown(server);
        this.cleanup = new EditorRuntimeCleanup(server, maps, worlds, runtimes);
        this.checkpoints = new EditorCheckpointPublication(server, maps, repository, worlds, revisionCommitter, runtimes, panoramas, cleanup, this::cancel, serverTasks);
        this.cleanup.setReleaseBlocked(checkpoints::releaseBlocked);
        this.maxWorkspaces = maxWorkspaces;
        this.creationAdmission = creationAdmission;
    }

    public void open(ServerPlayer editor, String mapId) {
        if (closing) throw new IllegalStateException("Editor worlds are shutting down");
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
            if (loading.get().admission != null || loading.get().cancelled)
                throw VeiledOperationException.translated("error.veiled.map.preparing_for_edit");
            loading.get().waiting.put(editor.getUUID(), editor);
            return;
        }
        requireWorkspaceCapacity();
        MapDefinition definition = repository.requireEditable(mapId);
        requireBoundaryProtocol(editor, definition);
        if (MapDefinitionMigration.isLegacyWorldReference(definition)) {
            throw VeiledOperationException.translated("error.veiled.map.legacy_dimension_reference",
                mapId, definition.worldTemplateId());
        }
        var source = publishedEditorSource(definition);
        if (source == null && !worlds.templateState(definition, net.methanium.veiled.infrastructure.world.WorldPurpose.EDIT).canPrepare()) {
            throw VeiledOperationException.translated("error.veiled.map.missing_template",
                mapId, definition.worldTemplateId() + "@" + definition.artifactRevision());
        }
        workspace = maps.reserveWorkspace(definition);
        UUID workspaceId = workspace.id();
        try {
            queue(editor, mapId, () -> worlds.openEditorWorld(definition, workspaceId, source), null);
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
            legacy.gameDefaults() == null ? net.methanium.veiled.config.model.GameConfigs.standard() : legacy.gameDefaults(),
            Math.max(1L, legacy.revision() + 1L), legacy.meetingArea(), legacy.cartography(),
            Math.max(1L, legacy.revision() + 1L), legacy.kind(), legacy.spatial(), legacy.panorama(), legacy.paths(), legacy.boundaryCompilerVersion());
        queue(administrator, mapId, () -> worlds.openMigrationWorld(legacy, administrator.getUUID()), null,
            runtime -> {
                requireEditorActor(administrator);
                maps.requireWaitingForAdministration();
                return revisionCommitter.commitDraftAsync(runtime, migrated, new MapRevisionCommitter.MetadataCommit(
                    () -> {
                        if (!repository.requireForMigration(mapId).equals(legacy))
                            throw new IllegalStateException("Migration source changed");
                    },
                    () -> repository.persistDefinition(migrated, true), repository::installPersisted))
                    .thenAcceptAsync(outcome -> {
                        MapRevisionCommitter.requireComplete(outcome);
                        if (server.getPlayerList().getPlayer(administrator.getUUID()) == administrator && !administrator.isRemoved())
                            administrator.sendSystemMessage(Component.translatable("command.veiled.map.migrated", mapId));
                    }, server);
            });
    }

    public CompletableFuture<Void> create(ServerPlayer editor, String mapId, double radius, WorldSource source,
            MapKind kind, Runnable authority) {
        UUID workspaceId = UUID.randomUUID();
        return queueCreation(editor, mapId, authority, work -> {
            if (kind == MapKind.MATCH) requireV2BoundaryProtocol(editor);
            work.open = runtime -> initializeNewEditor(editor, mapId, runtime, workspaceId, kind);
            return takeCreation(work, worlds.openNewEditorWorld(mapId, workspaceId, radius, source));
        });
    }

    public CompletableFuture<Void> cloneMap(ServerPlayer editor, String sourceId, String targetId, boolean lobby,
            Runnable authority) {
        MapDefinition selected = repository.require(sourceId);
        if (lobby && selected.kind() != MapKind.LOBBY) throw new IllegalArgumentException("A published lobby is required");
        var sourcePublication = forkPublication(sourceId);
        var published = publishedEditorSource(selected);
        MapDefinition source = published == null ? selected : published.definition();
        requireBoundaryProtocol(editor, source);
        UUID workspaceId = published == null ? UUID.randomUUID()
            : net.methanium.veiled.map.persistence.LegacySourceReader.identity("fork/" + targetId + "/" + published.publicationId());
        Runnable sourceCurrent = () -> {
            if (selected != repository.get(sourceId) || !sourcePublication.equals(forkPublication(sourceId))) {
                throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");
            }
        };
        return queueCreation(editor, targetId, authority, work -> {
            sourceCurrent.run();
            if (published == null) {
                if (!worlds.templateState(source, net.methanium.veiled.infrastructure.world.WorldPurpose.EDIT).canPrepare()) {
                    throw VeiledOperationException.translated("error.veiled.map.source_template_unavailable");
                }
                work.open = runtime -> {
                    sourceCurrent.run();
                    openLegacyFork(work, runtime, workspaceId, source);
                };
                return takeCreation(work, worlds.openForkEditorWorld(source, targetId, workspaceId, null));
            }

            var fork = revisionCommitter.reserveFork(repository, published, targetId, workspaceId, editor.getUUID(), work.target);
            work.fork = fork;
            work.target = null;
            work.open = runtime -> {
                sourceCurrent.run();
                openCanonicalFork(work, runtime, workspaceId);
            };
            return fork.create(() -> {
                requireCreationAuthority(editor, targetId, authority);
                sourceCurrent.run();
                return takeCreation(work, worlds.openForkEditorWorld(source, targetId, workspaceId, published));
            });
        });
    }

    private void openCanonicalFork(PendingEditor work, RuntimeMap runtime, UUID workspaceId) {
        var editor = work.editor;
        var committed = work.fork.requireAdoption(runtime, workspaceId);
        maps.requireCanEdit(editor, work.mapId);
        if (maps.workspace(work.mapId) != null) throw new IllegalStateException("Fork workspace is already attached");
        requireBoundaryProtocol(editor, committed);
        runtimes.bind(editor.getUUID(), runtime, workspaceId);
        try { maps.edit(editor, work.mapId); }
        catch (RuntimeException failure) {
            runtimes.remove(editor.getUUID(), runtime);
            throw failure;
        }
        enterEditorScene(editor, runtime, committed.daySpawn());
    }

    private void openLegacyFork(PendingEditor work, RuntimeMap runtime, UUID workspaceId, MapDefinition source) {
        var editor = work.editor;
        maps.requireCanCreate(editor, work.mapId);
        requireBoundaryProtocol(editor, source);
        MapDraft draft = MapDraft.fork(work.mapId, source);
        runtimes.bind(editor.getUUID(), runtime, workspaceId);
        try {
            maps.create(editor, draft);
        } catch (RuntimeException failure) {
            runtimes.remove(editor.getUUID(), runtime);
            throw failure;
        }
        enterEditorScene(editor, runtime, draft.daySpawn());
    }

    private PublishedMatchSource publishedEditorSource(MapDefinition definition) {
        return net.methanium.veiled.infrastructure.world.SelectedMapSource.publication(repository, definition).orElse(null);
    }

    private record ForkPublication(UUID operation, PathSourceRepository.Revision source) {}

    private java.util.Optional<ForkPublication> forkPublication(String id) {
        return repository.sourcePublication(id).map(value -> new ForkPublication(value.operationId(), value.source()));
    }

    private static VerticalPlayBounds initialVerticalBounds(PositionRegion spawn, net.minecraft.server.level.ServerLevel level) {
        int floorY = net.minecraft.core.BlockPos.containing(spawn.x(), spawn.y() - 1.0, spawn.z()).getY();
        return new VerticalPlayBounds(Math.max(level.getMinY(), floorY - VerticalPlayBounds.DEFAULT_MARGIN),
            Math.min(level.getMaxY(), floorY + VerticalPlayBounds.DEFAULT_MARGIN));
    }

    private void initializeNewEditor(ServerPlayer editor, String mapId, RuntimeMap runtime, UUID workspaceId, MapKind kind) {
        maps.requireCanCreate(editor, mapId);
        if (kind == MapKind.MATCH) requireV2BoundaryProtocol(editor);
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
        enterEditorScene(editor, runtime, spawn);
    }

    private void openExistingEditor(ServerPlayer editor, String mapId,
            RuntimeMap runtime, MapDefinition definition) {
        requireEditorActor(editor);
        maps.requireCanEdit(editor, mapId);
        requireBoundaryProtocol(editor, definition);
        UUID id = editor.getUUID();
        var workspace = maps.workspace(mapId);
        if (workspace == null) runtimes.bind(id, runtime);
        else runtimes.bind(id, runtime, workspace.id());
        try {
            maps.edit(editor, mapId);
            checkpoints.restoreRecovery(maps.workspaceFor(id));
        } catch (RuntimeException failure) {
            runtimes.remove(id, runtime);
            throw failure;
        }
        PositionRegion spawn = definition.daySpawn();
        if (spawn == null) spawn = worlds.finishNewEditorWorld(runtime);
        enterEditorScene(editor, runtime, spawn);
        checkpoints.detached.release(maps.workspaceFor(id));
        cleanup.reattached(runtime);
    }

    private void enterEditorScene(ServerPlayer editor, RuntimeMap runtime, PositionRegion spawn) {
        editor.setGameMode(GameType.CREATIVE);
        worlds.leaveScene(editor);
        MinecraftPlayerAdapter.teleport(editor, runtime.level(), spawn);
    }

    private void requireEditorActor(ServerPlayer editor) {
        if (!server.isSameThread()) throw new IllegalStateException("Editor admission outside server thread");
        if (server.getPlayerList().getPlayer(editor.getUUID()) != editor || editor.isRemoved())
            throw new IllegalStateException("Editor connection is no longer current");
        if (!net.methanium.veiled.command.CommandAccess.administrator(editor.createCommandSourceStack()))
            throw VeiledOperationException.translated("error.veiled.permission_denied");
    }

    private static void requireBoundaryProtocol(ServerPlayer editor, MapDefinition definition) {
        if (definition.boundaryContract().equals(net.methanium.veiled.position.boundary.BoundaryGeometryContract.V2)) {
            requireV2BoundaryProtocol(editor);
        }
    }

    private static void requireV2BoundaryProtocol(ServerPlayer editor) {
        if (!net.methanium.veiled.server.spatial.SpatialBoundaryService.supportsV2(editor))
            throw VeiledOperationException.translated("disconnect.veiled.boundary_protocol");
    }

    private void requireNoPending(ServerPlayer editor, String mapId) {
        requireWorkspaceCapacity();
        if (hasPendingPreparation(editor.getUUID())) throw VeiledOperationException.translated("error.veiled.map.editor_world_loading");
        if (pending.values().stream().anyMatch(value -> value.mapId.equals(mapId))) {
            throw VeiledOperationException.translated("error.veiled.map.preparing_for_edit");
        }
    }

    private void requireCreationAuthority(ServerPlayer editor, String mapId, Runnable authority) {
        requireEditorActor(editor);
        authority.run();
        maps.requireCanCreate(editor, mapId);
    }

    private CompletableFuture<Void> queueCreation(ServerPlayer editor, String mapId, Runnable authority,
            Function<PendingEditor, CompletableFuture<RuntimeMap>> create) {
        requireCreationAuthority(editor, mapId, authority);
        requireNoPending(editor, mapId);
        var work = new PendingEditor(editor, mapId, null, true);
        work.admission = new CompletableFuture<>();
        var check = creationAdmission.begin(mapId);
        work.target = check.reservation();
        pending.put(work.id, work);

        var created = check.verified().thenComposeAsync(ignored -> {
            if (work.cancelled || closing || pending.get(work.id) != work) {
                throw new java.util.concurrent.CancellationException("Editor creation cancelled");
            }
            requireCreationAuthority(editor, mapId, authority);
            var preparation = create.apply(work);
            var open = work.open;
            work.open = runtime -> {
                requireEditorActor(editor);
                authority.run();
                open.accept(runtime);
            };
            work.admission.complete(null);
            return preparation;
        }, serverTasks).whenComplete((ignored, failure) -> {
            if (failure != null) work.admission.completeExceptionally(failure);
        });
        prepare(work, created, null);
        return work.admission.copy();
    }

    private void requireWorkspaceCapacity() {
        if (closing) throw new IllegalStateException("Editor worlds are shutting down");
        var active = new java.util.HashSet<>(runtimes.snapshot().values());
        if (active.size() + pending.size() + cleanup.deferredCount() >= maxWorkspaces) {
            throw VeiledOperationException.translated("error.veiled.map.editor_workspace_capacity", maxWorkspaces);
        }
    }

    private void queue(ServerPlayer editor, String mapId, Supplier<RuntimeCreation> create, Consumer<RuntimeMap> open) {
        queue(editor, mapId, create, open, null);
    }

    private void queue(ServerPlayer editor, String mapId, Supplier<RuntimeCreation> create,
            Consumer<RuntimeMap> open, Function<RuntimeMap, CompletableFuture<Void>> migration) {
        PendingEditor work = new PendingEditor(editor, mapId, open, migration == null);
        pending.put(work.id, work);
        try {
            prepare(work, takeCreation(work, create.get()), migration);
        } catch (RuntimeException failure) {
            pending.remove(work.id, work);
            throw failure;
        }
    }

    private CompletableFuture<RuntimeMap> takeCreation(PendingEditor work, RuntimeCreation creation) {
        work.creation = creation;
        if (work.cancelled) creation.cancel();
        return creation.result().thenApplyAsync(ignored -> {
            work.runtime = creation.take();
            return work.runtime;
        }, serverTasks);
    }

    private void prepare(PendingEditor work, CompletableFuture<RuntimeMap> created,
            Function<RuntimeMap, CompletableFuture<Void>> migration) {
        work.ready = created.thenComposeAsync(runtime -> {
            CompletableFuture<Void> ready = new CompletableFuture<>();
            var owner = new net.methanium.veiled.server.diagnostic.ServerDiagnostics.EditorPreparation(work.id, runtime.definition().revision());
            nextTick.scheduleEditorPreparation(server, owner, () -> {
                if (work.cancelled) {
                    ready.complete(null);
                    return;
                }
                try {
                    var preparation = migration == null ? worlds.prepareEditorWorld(runtime) : migration.apply(runtime);
                    preparation.whenComplete((ignored, failure) -> {
                        if (failure == null) ready.complete(null);
                        else ready.completeExceptionally(failure);
                    });
                } catch (RuntimeException failure) {
                    ready.completeExceptionally(failure);
                }
            }, () -> ready.cancel(false));
            return ready;
        }, serverTasks);
    }

    public void tick() {
        checkpoints.tick();
        for (PendingEditor work : java.util.List.copyOf(pending.values())) {
            if (!preparationSettled(work)) continue;
            pending.remove(work.id, work);
            try {
                finishPreparation(work);
            } finally {
                releaseCreation(work.target, work.fork);
            }
        }
    }

    private void finishPreparation(PendingEditor work) {
        if (work.admission != null && work.admission.isCompletedExceptionally()
                && work.creation == null && work.fork == null) return;
        if (work.fork != null) {
            if (work.runtime == null) work.runtime = work.fork.runtime();
        }
        try {
            if (!work.cancelled) work.ready.getNow(null);
            var connected = work.waiting.values().stream().filter(player ->
                server.getPlayerList().getPlayer(player.getUUID()) == player).toList();
            if (!work.cancelled && !connected.isEmpty()) {
                if (work.prepare && work.open == null) {
                    for (var editor : connected) {
                        try { openExistingEditor(editor, work.mapId, work.runtime, repository.requireEditable(work.mapId)); }
                        catch (RuntimeException failure) {
                            runtimes.remove(editor.getUUID(), work.runtime);
                            maps.abandonStaleSession(editor.getUUID());
                            reportPreparationFailure(editor, work.mapId, failure);
                        }
                    }
                } else if (work.open != null) {
                    work.open.accept(work.runtime);
                }
                if (work.prepare && runtimes.snapshot().containsValue(work.runtime)) {
                    worlds.releasePreparation(work.runtime);
                    return;
                }
            }
        } catch (RuntimeException failure) {
            if (work.admission == null || !work.admission.isCompletedExceptionally()) {
                net.methanium.veiled.Veiled.LOGGER.error("Could not prepare editor world for {}", work.mapId, failure);
                for (var editor : work.waiting.values()) reportPreparationFailure(editor, work.mapId, failure);
            }
        }
        if (work.runtime != null && runtimes.snapshot().containsValue(work.runtime)) return;
        if (work.runtime != null && (work.target != null || work.fork != null)) {
            var reservation = work.target;
            var fork = work.fork;
            cleanup.defer(work.runtime, () -> releaseCreation(reservation, fork));
            work.target = null;
            work.fork = null;
        }
        var abandoned = maps.workspace(work.mapId);
        if (abandoned != null && abandoned.participants().isEmpty()) maps.forgetIdleWorkspace(abandoned);
        if (work.runtime == null) return;
        runtimes.remove(work.editor.getUUID(), work.runtime);
        maps.abandonStaleSession(work.editor.getUUID());
        try { cleanup.discard(work.editor, work.runtime); }
        catch (RuntimeException failure) {
            cleanup.defer(work.runtime);
            net.methanium.veiled.Veiled.LOGGER.error("Could not discard editor runtime {}",
                work.runtime.runtimeId(), failure);
        }
    }

    private void reportPreparationFailure(ServerPlayer editor, String mapId, RuntimeException failure) {
        if (editor.isRemoved() || server.getPlayerList().getPlayer(editor.getUUID()) != editor) return;
        try {
            net.methanium.veiled.network.VeiledNetworking.sendFailure(editor, "prepare_editor",
                new net.methanium.veiled.server.diagnostic.OperationContext("error.veiled.operation.prepare_editor",
                    java.util.List.of(mapId)), failure);
        } catch (RuntimeException deliveryFailure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not report editor preparation failure for {}", mapId, deliveryFailure);
        }
    }

    private static void releaseCreation(MapStorageCoordinator.Reservation target,
            net.methanium.veiled.map.persistence.CanonicalMapFork fork) {
        if (target != null) target.close();
        if (fork != null) fork.close();
    }

    public boolean hasPendingPreparation() { return !pending.isEmpty(); }
    public boolean hasRegisteredRuntimes() { return runtimes.hasAny(); }

    public boolean hasPendingPreparationForMap(String mapId) {
        return pending.values().stream().anyMatch(work -> work.mapId.equals(mapId));
    }

    public boolean hasPendingPreparation(UUID administrator) {
        return pending.values().stream().anyMatch(work -> work.waiting.containsKey(administrator));
    }

    public boolean hasPendingSave(UUID editor) { return checkpoints.hasPendingSave(editor); }
    public java.util.List<String> saveDiagnostics() { return checkpoints.saveDiagnostics(); }
    public void save(ServerPlayer editor) { checkpoints.save(editor); }
    public CompletableFuture<Void> recoverCheckpoint(ServerPlayer editor) { return checkpoints.recover(editor); }

    public CompletableFuture<Void> checkpoint(ServerPlayer editor, MapDefinition definition) { return checkpoints.checkpoint(editor, definition); }
    public CompletableFuture<Void> checkpointDraft(ServerPlayer editor, MapDefinition definition) { return checkpoints.checkpointDraft(editor, definition); }
    public CompletableFuture<Void> checkpointDraftAndExit(ServerPlayer editor, MapDefinition definition) { return checkpoints.checkpointDraftAndExit(editor, definition); }
    public CompletableFuture<Void> saveAndExitPrepared(ServerPlayer editor, MapDefinition definition) { return checkpoints.saveAndExitPrepared(editor, definition); }

    public CompletableFuture<Void> exitPreserving(ServerPlayer editor) {
        var runtime = runtimes.requireCurrent(editor);
        var workspace = maps.workspaceFor(editor.getUUID());
        workspace.requireEditable();
        if (workspace.requiresCheckpoint(runtimes.worldRevision(runtime), runtimes.contentEvidence(runtime))) {
            return checkpointDraftAndExit(editor, maps.prepareDraftSave(editor));
        }

        cancel(editor);
        return CompletableFuture.completedFuture(null);
    }

    public void cancel(ServerPlayer editor) {
        var workspace = maps.workspaceFor(editor.getUUID());
        if (workspace != null && workspace.state() == MapEditorWorkspace.State.SAVING) workspace.requireEditable();
        PendingEditor work = pending.values().stream().filter(value -> value.waiting.containsKey(editor.getUUID())).findFirst().orElse(null);
        if (work != null) {
            removeWaitingEditor(work, editor.getUUID());
            return;
        }
        cleanup.cancel(editor);
    }

    public void deferDisconnected(UUID editorId) {
        PendingEditor work = pending.values().stream().filter(value -> value.waiting.containsKey(editorId)).findFirst().orElse(null);
        if (work != null) {
            removeWaitingEditor(work, editorId);
        }
        var workspace = maps.workspaceFor(editorId);
        if (workspace != null && workspace.participants().size() == 1) checkpoints.detached.retain(workspace);
        cleanup.deferDisconnected(editorId);
    }

    public int releaseEmptyDeferredCleanup() { return cleanup.releaseEmptyDeferredCleanup(); }
    public boolean hasDeferredCleanup() { return cleanup.hasDeferredCleanup(); }

    private void removeWaitingEditor(PendingEditor work, UUID editor) {
        work.waiting.remove(editor);
        if (work.waiting.isEmpty()) cancelPendingEditor(work);
    }

    private void cancelPendingEditor(PendingEditor work) {
        if (work.cancelled) return;
        work.cancelled = true;
        try {
            if (work.fork != null) work.fork.cancel();
            if (work.creation != null) work.creation.cancel();
        } finally {
            if (work.prepare && work.runtime != null) worlds.cancelPreparation(work.runtime);
        }
    }
    public int retryDeferredCleanup() {
        checkpoints.detached.retry();
        return cleanup.retryDeferredCleanup();
    }

    private static boolean preparationSettled(PendingEditor work) {
        return work.ready != null && work.ready.isDone()
            && (work.creation == null || work.creation.settlementState() == java.util.concurrent.Future.State.SUCCESS);
    }

    public boolean shutdown(ShutdownDeadline deadline) {
        if (!closing) {
            closing = true;
            for (var administrator : runtimes.snapshot().keySet()) {
                checkpoints.detached.retain(maps.workspaceFor(administrator));
            }
        }
        var opening = java.util.List.copyOf(pending.values());
        for (var work : opening) cancelPendingEditor(work);
        if (!checkpoints.shutdown(deadline)) return false;

        for (var work : opening) {
            if (!deadline.await(server, () -> {
                nextTick.runScheduled(server);
                worlds.tickRetirementDuringShutdown();
                if (work.creation != null && work.creation.settlementState() != java.util.concurrent.Future.State.RUNNING)
                    work.creation.settled().join();
                return preparationSettled(work);
            })) return false;
        }
        tick();
        if (!cleanup.shutdown(deadline)) return false;
        var cartography = maps.drainCartography();
        if (!deadline.await(server, cartography::isDone)) return false;
        cartography.join();
        return true;
    }


    boolean releaseOrDefer(RuntimeMap runtime, UUID editorId, String operation) {
        return cleanup.releaseOrDefer(runtime, editorId, operation);
    }

}

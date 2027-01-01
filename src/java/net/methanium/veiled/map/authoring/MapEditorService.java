package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.capture.CartographyBlockColorSampler;
import net.methanium.veiled.map.authoring.capture.CartographyTerrainPainter;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.PanoramaStore;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.validation.ValidationReport;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.server.runtime.VeiledOperationException;

public final class MapEditorService {
    public record PanoramaContext(UUID session, UUID workspace, long draftRevision, long worldRevision) {}
    public synchronized boolean ownsPanoramaRevision(UUID actor,UUID session,long revision) { return panoramaCommands.ownsPanoramaRevision(actor, session, revision); }
    public synchronized PanoramaContext panoramaContext(ServerPlayer actor, UUID attachment, long revision) { return panoramaCommands.panoramaContext(actor, attachment, revision); }
    public synchronized void attachPanorama(ServerPlayer actor, PanoramaContext captured, PanoramaStore.VerifiedPanorama media, float yaw) { panoramaCommands.attachPanorama(actor, captured, media, yaw); }
    public synchronized net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef panorama(UUID actor) { return panoramaCommands.panorama(actor); }
    public synchronized void editPanorama(ServerPlayer actor, UUID attachment, long revision, boolean remove, float yaw) { panoramaCommands.editPanorama(actor, attachment, revision, remove, yaw); }
    private final Map<UUID, MapEditorSession> sessions = new HashMap<>();
    private final Map<String, MapEditorWorkspace> workspaces = new HashMap<>();
    private final java.util.List<CompletableFuture<Void>> cartographyRetirements = new java.util.ArrayList<>();
    private final MapEditorGeometryCommands geometry;
    private final MapEditorPathCommands paths;
    private final MapEditorCartographyCommands cartography;
    private final MapEditorPanoramaCommands panoramaCommands;
    private final MapEditorValidationProjection validationProjection;
    private final MapRepository maps;
    final EditorRuntimeRegistry editorWorlds;
    private final MapEditorListener listener;
    final WorldBrushController worldBrush;
    final CartographyTerrainPainter terrainPainter;

    public MapEditorService(MapRepository maps, EditorRuntimeRegistry editorWorlds) {
        this(maps, editorWorlds, MapEditorListener.NO_OP);
    }

    public MapEditorService(MapRepository maps, EditorRuntimeRegistry editorWorlds,
            MapEditorListener listener) {
        this.maps = maps;
        this.validationProjection = new MapEditorValidationProjection(maps, editorWorlds);
        this.editorWorlds = editorWorlds;
        this.geometry = new MapEditorGeometryCommands(this);
        this.paths = new MapEditorPathCommands(this);
        this.cartography = new MapEditorCartographyCommands(this);
        this.panoramaCommands = new MapEditorPanoramaCommands(this);
        this.listener = listener;
        var sampler = new CartographyBlockColorSampler();
        worldBrush = new WorldBrushController(editorWorlds, sampler);
        terrainPainter = new CartographyTerrainPainter(sampler);
    }

    public synchronized void requireCanCreate(ServerPlayer admin, String id) {
        requireValidId(id);
        if (sessions.containsKey(admin.getUUID())) throw VeiledOperationException.translated("error.veiled.map.already_editing");
        maps.requireDeletionIdentitiesAvailable(id, id);
        if (maps.hasKnownId(id)) {
            throw VeiledOperationException.translated("error.veiled.map.duplicate_id", id);
        }
        if (workspaces.containsKey(id)) throw VeiledOperationException.translated("error.veiled.map.duplicate_id", id);
    }

    public synchronized void requireCanEdit(ServerPlayer admin, String id) {
        requireValidId(id);
        if (sessions.containsKey(admin.getUUID())) throw VeiledOperationException.translated("error.veiled.map.already_editing");
        if (maps.getEditable(id) == null && !workspaces.containsKey(id)) throw VeiledOperationException.translated("error.veiled.map.unknown_id", id);
        if (workspaces.containsKey(id) && workspaces.get(id).state() != MapEditorWorkspace.State.LOADING)
            workspaces.get(id).requireEditable();
    }

    public synchronized MapDraft editing(UUID administrator) {
        MapEditorSession session = sessions.get(administrator);
        return session == null ? null : session.document().draft();
    }

    public synchronized boolean hasActiveSession(UUID administrator) {
        return sessions.containsKey(administrator);
    }

    public synchronized MapDraft createMap(ServerPlayer admin, String id, double radius) {
        return createMap(admin, id, id, radius);
    }

    public synchronized MapDraft createMap(ServerPlayer admin, String id, String templateId, double radius) {
        return createMap(admin, id, templateId,
            new CircularPlayArea(admin.getX(), admin.getZ(), radius), null);
    }

    public synchronized MapDraft createMap(ServerPlayer admin, String id, String templateId,
            PlayArea playArea, PositionRegion daySpawn) {
        requireCanCreate(admin, id);
        return createMap(admin, new MapDraft(id, id, templateId, playArea, daySpawn));
    }

    public synchronized MapDraft createMap(ServerPlayer admin, MapDraft draft) {
        requireCanCreate(admin, draft.id());
        maps.requireDeletionIdentitiesAvailable(draft.id(), draft.worldTemplateId());
        attach(admin, newWorkspace(draft, 0L, false, editorWorlds.require(admin.getUUID()),
            CartographyReadLease.retainDocument(draft.cartography())));
        notifyOpened(admin.getUUID(), status(admin.getUUID()));
        return draft;
    }

    public synchronized MapDraft createMap(ServerPlayer admin, String id, String templateId,
            PlayArea playArea, VerticalPlayBounds bounds, PositionRegion spawn) {
        MapDraft draft = new MapDraft(id, id, templateId, playArea, spawn);
        draft.setVerticalBounds(bounds);
        return createMap(admin, draft);
    }

    public synchronized MapDraft editMap(ServerPlayer admin, String id) {
        requireCanEdit(admin, id);
        MapEditorWorkspace existing = workspaces.get(id);
        if (existing != null) {
            if (existing.state() == MapEditorWorkspace.State.LOADING) {
                var runtime = editorWorlds.require(admin.getUUID());
                existing.document().initializeNormalized(draft -> {
                    draft.setVerticalBounds(draft.verticalBounds()
                        .clampedTo(runtime.level().getMinY(), runtime.level().getMaxY()));
                    return draft;
                });
                existing.ready(runtime);
            }
            attach(admin, existing);
            notifyOpened(admin.getUUID(), status(admin.getUUID()));
            publishChanged(admin.getUUID());
            return existing.document().draft();
        }
        MapDefinition map = maps.getEditable(id);
        MapDraft draft = MapDraft.from(map);
        var level = editorWorlds.require(admin.getUUID()).level();
        draft.setVerticalBounds(draft.verticalBounds().clampedTo(level.getMinY(), level.getMaxY()));
        attach(admin, newWorkspace(draft, map.revision(), true, editorWorlds.require(admin.getUUID()), maps.retainCartography(map)));
        notifyOpened(admin.getUUID(), status(admin.getUUID()));
        return draft;
    }

    public synchronized void cancel(ServerPlayer admin) {
        var workspace = workspaceFor(admin.getUUID());
        if (workspace != null && workspace.state() == MapEditorWorkspace.State.SAVING) workspace.requireEditable();
        cartography.clearCorner(admin.getUUID());
        MapEditorSession session = sessions.remove(admin.getUUID());
        if (session != null) {
            detach(session, EditorDetachReason.EXPLICIT_DISCARD);
            notifyClosed(admin.getUUID(), session.sessionId());
        }
    }

    public synchronized java.util.concurrent.CompletableFuture<ValidationReport> awaitPublicationTerrain(
            MapEditorWorkspace workspace, MapDefinition map) {
        return validationProjection.awaitTerrain(map, workspace);
    }

    public synchronized void requireValidPublication(MapEditorWorkspace workspace, MapDefinition map,
            ValidationReport cartographyReport, ValidationReport terrainReport) {
        var report = validationProjection.recordCartography(map, workspace, cartographyReport, terrainReport);
        boolean valid = report.valid();
        if (map.cartography() != null || !valid) {
            workspace.document().refreshPresentation();
            publishWorkspaceChanged(workspace);
        }
        if (!valid) {
            throw VeiledOperationException.validation("error.veiled.map.publish_blocked", report.issues());
        }
    }

    public synchronized MapDefinition prepareDraftSave(ServerPlayer admin) {
        MapEditorSession session = session(admin);
        session.workspace().requireEditable();
        worldBrush.suspend(admin);
        return prepareDraftSave(session.workspace());
    }

    public synchronized MapDefinition prepareDraftSave(MapEditorWorkspace workspace) {
        if (workspaces.get(workspace.mapId()) != workspace) throw new IllegalStateException("Workspace is no longer current");
        workspace.requireEditable();
        MapEditorDocument document = workspace.document();
        MapDraft draft = document.draft();
        maps.requireDeletionIdentitiesAvailable(draft.id(), draft.worldTemplateId());
        MapDefinition current = maps.getEditable(draft.id());
        if (document.persisted() && (current == null || current.revision() != document.baseMapRevision())) {
            throw VeiledOperationException.translated("error.veiled.map.changed_since_edit_start");
        }
        MapDefinition map = draft.build(document.persisted() ? Math.incrementExact(document.baseMapRevision()) : 1L);
        if (maps.templateUsedByOtherMap(map.worldTemplateId(), map.id())) {
            throw VeiledOperationException.translated("error.veiled.map.template_shared");
        }
        return map;
    }

    public synchronized void acknowledgeCheckpoint(UUID workspaceId, MapRepository.PersistedDefinition receipt, MapDraftState savedState, long worldRevision) {
        MapEditorWorkspace workspace = workspace(workspaceId);
        if (!workspace.mapId().equals(receipt.definition().id())) throw new IllegalStateException("Checkpoint owner changed");
        workspace.markSaved(receipt.definition().revision(), worldRevision, savedState);
        publishWorkspaceChanged(workspace);
    }

    public synchronized boolean hasActiveSessions() { return !workspaces.isEmpty(); }

    public synchronized boolean hasActiveSessionFor(String mapId) { return workspaces.containsKey(mapId); }

    public synchronized void undo(ServerPlayer admin) {
        session(admin).workspace().requireEditable();
        if (!session(admin).document().undo()) throw VeiledOperationException.translated("error.veiled.map.nothing_to_undo");
        publishChanged(admin.getUUID());
    }

    public synchronized void redo(ServerPlayer admin) {
        session(admin).workspace().requireEditable();
        if (!session(admin).document().redo()) throw VeiledOperationException.translated("error.veiled.map.nothing_to_redo");
        publishChanged(admin.getUUID());
    }

    public synchronized void undoCartography(ServerPlayer admin) {
        var current = session(admin);
        current.workspace().requireEditable();
        if (!current.document().undoCartography()) throw VeiledOperationException.translated("error.veiled.map.nothing_to_undo");
        publishChanged(admin.getUUID());
    }

    public synchronized void redoCartography(ServerPlayer admin) {
        var current = session(admin);
        current.workspace().requireEditable();
        if (!current.document().redoCartography()) throw VeiledOperationException.translated("error.veiled.map.nothing_to_redo");
        publishChanged(admin.getUUID());
    }

    public synchronized MapEditorStatus status(UUID administrator) {
        MapEditorSession session = sessions.get(administrator);
        if (session == null) return null;
        var document = session.document();
        MapDefinition definition = document.draft().build();
        var validation = validationProjection.validation(definition, session.workspace());
        var evidence = validation.evidence();
        var source = maps.pathSourceHead(definition.id()).orElse(null);
        var publishedSource = maps.sourceCatalogueEntry(definition.id()).map(entry -> entry.identity().source()).orElse(null);
        return new MapEditorStatus(administrator, session.sessionId(), document.draftRevision(), document.viewRevision(),
            session.workspace().hasUnsavedChanges(editorWorlds.worldRevision(session.workspace().runtime())),
            document.canUndo(), document.canRedo(), definition, validation.report(),
            session.workspace().participants().stream().map(participant -> editorName(session.workspace(), participant.administrator())).toList(),
            session.workspace().state() == MapEditorWorkspace.State.SAVING, document.undoAuthor(), document.cartographyRevision(),
            document.canUndoCartography(), document.canRedoCartography(), evidence, session.workspace().progress(),
            document.pathSourceRevision(), source, publishedSource);
    }

    private String editorName(MapEditorWorkspace workspace, UUID administrator) {
        var player = workspace.runtime().level().getServer().getPlayerList().getPlayer(administrator);
        return player == null ? administrator.toString() : player.getName().getString();
    }

    private MapEditorSession requireActionSession(ServerPlayer admin, UUID sessionId, long observedRevision) {
        MapEditorSession current = session(admin);
        if (!current.sessionId().equals(sessionId)) {
            throw VeiledOperationException.translated("error.veiled.map.editor_session_inactive");
        }
        if (observedRevision != current.document().draftRevision()) {
            notifyChanged(admin.getUUID(), status(admin.getUUID()));
            throw VeiledOperationException.translated("error.veiled.map.editor_action_stale");
        }
        return current;
    }

    public record CartographyCommit(long revision, Runnable deliverView) {}

    public synchronized CompletableFuture<CartographyCommit> transformCartography(ServerPlayer admin, UUID sessionId,
            long observedRevision, MapEditorAction action, WorldIoExecutor worker) {
        return cartography.submit(admin, requireActionSession(admin, sessionId, observedRevision), action, worker);
    }

    boolean ownsSession(MapEditorSession session) {
        return sessions.get(session.administrator()) == session;
    }

    public synchronized void applyAction(ServerPlayer admin, UUID sessionId,
            long observedRevision, MapEditorAction action) {
        var current = requireActionSession(admin, sessionId, observedRevision);
        if (maps.pathSourceHead(current.workspace().mapId()).isPresent() && action instanceof MapEditorAction.PathEdit) {
            throw VeiledOperationException.translated("error.veiled.map.path_edit_protocol");
        }
        switch (action) {
            case MapEditorAction.PutLocation value -> mutate(admin, draft -> draft.putLocation(value.location()));
            case MapEditorAction.RemoveLocation value -> mutate(admin, draft -> draft.removeLocation(value.id()));
            case MapEditorAction.PutTriggerVolume value -> mutate(admin, draft -> draft.putTriggerVolume(value.volume()));
            case MapEditorAction.RemoveTriggerVolume value -> mutate(admin, draft -> draft.removeTriggerVolume(value.id()));
            case MapEditorAction.CreatePathPoint value -> paths.create(admin, value);
            case MapEditorAction.ConnectPathPoints value -> paths.connect(admin, value);
            case MapEditorAction.DepartPathDestination value -> paths.depart(admin, value);
            case MapEditorAction.DeletePathPoint value -> paths.deletePoint(admin, value);
            case MapEditorAction.DeletePathLink value -> paths.deleteLink(admin, value);
            case MapEditorAction.SetPathLinkPreference value -> paths.setPreference(admin, value);
            case MapEditorAction.MovePathPoint value -> paths.move(admin, value);
            case MapEditorAction.SplitPathLink value -> paths.split(admin, value);
            case MapEditorAction.EditPathBinding value -> paths.editBinding(admin, value);
            case MapEditorAction.Place value -> geometry.place(admin, value.target());
            case MapEditorAction.Clear value -> geometry.clearTarget(admin, value.target());
            case MapEditorAction.Goto value -> gotoMarker(admin, value.target());
            case MapEditorAction.GotoIssue value -> {
                var issues = status(admin.getUUID()).validation().issues().stream().filter(issue ->
                    issue.code().equals(value.code()) && issue.path().equals(value.path())
                        && java.util.Objects.equals(issue.location(), value.location())
                        && java.util.Objects.equals(value.target(),
                            net.methanium.veiled.map.authoring.target.EditorTargetProjection.fromValidationPath(issue.path()))).count();
                if (issues != 1 || value.target() == null && value.location() == null)
                    throw VeiledOperationException.translated("error.veiled.map.editor_action_stale");
                if (value.target() != null) gotoMarker(admin, value.target());
                else geometry.gotoPosition(admin, value.location().toBlockPos());
            }
            case MapEditorAction.Resize value -> resize(admin, value.target(), value.radius());
            case MapEditorAction.SetVerticalTolerance value -> setVerticalTolerance(admin, value.target(), value.tolerance());
            case MapEditorAction.Rotate value -> rotate(admin, value.target(), value.yaw(), value.pitch());
            case MapEditorAction.Undo ignored -> undo(admin);
            case MapEditorAction.Redo ignored -> redo(admin);
            case MapEditorAction.UndoCartography ignored -> undoCartography(admin);
            case MapEditorAction.RedoCartography ignored -> redoCartography(admin);
            case MapEditorAction.AddSlot ignored -> addSlot(admin);
            case MapEditorAction.InsertSlot value -> insertSlot(admin, value.index());
            case MapEditorAction.RemoveSlot value -> removeSlot(admin, value.index());
            case MapEditorAction.MoveSlot value -> moveSlot(admin, value.from(), value.to());
            case MapEditorAction.SwapSlots value -> swapSlots(admin, value.first(), value.second());
            case MapEditorAction.AddExecution value -> addExecutionPosition(admin, value.radius());
            case MapEditorAction.RemoveExecution value -> removeExecutionPosition(admin, value.index());
            case MapEditorAction.SetPlayAreaRadius value -> setMapRadius(admin, value.radius());
            case MapEditorAction.SetPlayArea value -> {
                editorWorlds.requireCurrent(admin);
                mutate(admin, draft -> draft.setPlayArea(java.util.Objects.requireNonNull(value.area())));
            }
            case MapEditorAction.SetPlayAreaCenter ignored -> setPlayAreaCenter(admin);
            case MapEditorAction.SetVerticalBounds value -> setVerticalBounds(admin, value.minY(), value.maxY());
            case MapEditorAction.SetDisplayName value -> setDisplayName(admin, value.name());
            case MapEditorAction.SetGameDefault value -> setGameDefault(admin, value.setting(), value.value());
            case MapEditorAction.Save ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.SaveDraft ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.SaveDraftAndExit ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.Exit ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.SaveAndExit ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.Cancel ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.InspectAcoustic ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.FitVerticalBounds ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            default -> cartography.apply(admin, current, action);
        }
    }

    synchronized void requirePathEdit(ServerPlayer admin, long draftRevision, MapEditorAction.PathEdit action) {
        var current = session(admin);
        current.workspace().requireEditable();
        editorWorlds.requireCurrent(admin);
        if (current.document().draftRevision() != draftRevision) {
            throw VeiledOperationException.translated("error.veiled.map.editor_action_stale");
        }
        paths.validatePlacement(admin, current.document().draft(), action);
    }

    synchronized void pathSourceChanged(String mapId) {
        var workspace = workspaces.get(mapId);
        if (workspace == null) return;
        workspace.clearCompilationIssues();
        publishWorkspaceChanged(workspace);
    }

    public synchronized CompletableFuture<ValidationReport> validationReport(ServerPlayer admin) {
        var attachment = session(admin);
        var workspace = attachment.workspace();
        var definition = workspace.document().draft().build();
        var runtime = workspace.runtime();
        var documentRevision = workspace.document().draftRevision();
        var contentRevision = editorWorlds.worldRevision(runtime);
        var id = admin.getUUID();
        return validationProjection.awaitTerrain(definition, workspace).thenApplyAsync(terrain -> {
            synchronized (this) {
                if (sessions.get(id) != attachment || workspace.runtime() != runtime
                        || workspace.document().draftRevision() != documentRevision || editorWorlds.worldRevision(runtime) != contentRevision) {
                    throw VeiledOperationException.translated("error.veiled.map.editor_action_stale");
                }
                var report = validationProjection.recordCartography(definition, workspace,
                    new CartographyValidator().validate(definition.cartography()), terrain);
                publishChanged(id);
                return report;
            }
        }, admin.level().getServer());
    }

    public synchronized void abandon(UUID administrator) {
        detach(administrator, EditorDetachReason.EXPLICIT_DISCARD);
    }

    public synchronized void detach(UUID administrator, EditorDetachReason reason) {
        cartography.clearCorner(administrator);
        MapEditorSession session = sessions.remove(administrator);
        if (session != null) {
            detach(session, reason);
            notifyClosed(administrator, session.sessionId());
        }
    }

    public synchronized MapEditorWorkspace workspaceFor(UUID administrator) {
        var session = sessions.get(administrator);
        return session == null ? null : session.workspace();
    }

    public synchronized MapEditorWorkspace workspace(String mapId) { return workspaces.get(mapId); }

    public synchronized MapEditorWorkspace reserveWorkspace(MapDefinition definition) {
        if (workspaces.containsKey(definition.id())) throw new IllegalStateException("Workspace already exists");
        var workspace = new MapEditorWorkspace(UUID.randomUUID(), new MapEditorDocument(MapDraft.from(definition), definition.revision(), true, maps.retainCartography(definition)));
        workspaces.put(definition.id(), workspace);
        return workspace;
    }

    public synchronized void forgetIdleWorkspace(MapEditorWorkspace workspace) {
        if (!workspace.canForget())
            throw new IllegalStateException("Workspace still in use");
        if (workspaces.remove(workspace.mapId(), workspace)) {
            workspace.document().discardHistory();
            var retired = workspace.document().retireCartographyBacking();
            cartographyRetirements.removeIf(known -> known.isDone() && !known.isCompletedExceptionally());
            if (!retired.isDone() || retired.isCompletedExceptionally()) cartographyRetirements.add(retired);
            validationProjection.forgetWorkspace(workspace.id());
            workspace.clearPathPreview();
        }
    }

    public synchronized CompletableFuture<Void> drainCartography() {
        for (var workspace : java.util.List.copyOf(workspaces.values())) {
            if (workspace.canForget())
                forgetIdleWorkspace(workspace);
        }
        cartographyRetirements.removeIf(known -> known.isDone() && !known.isCompletedExceptionally());
        return CompletableFuture.allOf(cartographyRetirements.toArray(CompletableFuture[]::new));
    }

    public synchronized MapEditorWorkspace workspace(UUID id) {
        return workspaces.values().stream().filter(workspace -> workspace.id().equals(id)).findFirst().orElseThrow();
    }

    private MapEditorWorkspace newWorkspace(MapDraft draft, long revision, boolean persisted, RuntimeMap runtime,
            CartographyReadLease backing) {
        var workspace = new MapEditorWorkspace(editorWorlds.workspaceId(runtime), new MapEditorDocument(draft, revision, persisted, backing));
        workspace.ready(runtime);
        workspaces.put(draft.id(), workspace);
        return workspace;
    }

    private void attach(ServerPlayer admin, MapEditorWorkspace workspace) {
        cartography.clearCorner(admin.getUUID());
        sessions.put(admin.getUUID(), workspace.attach(admin.getUUID()));
        workspace.recordActor(new MapEditorWorkspace.Actor(admin.getUUID(), admin.getGameProfile().name()));
    }

    private void detach(MapEditorSession session, EditorDetachReason reason) {
        worldBrush.clear(session.administrator());
        cartography.clearCorner(session.administrator());
        var workspace = session.workspace();
        cartography.cancel(session);
        workspace.detach(session.administrator());
        if (reason == EditorDetachReason.EXPLICIT_DISCARD && workspace.participants().isEmpty()) {
            workspace.releaseCheckpointRetention();
        }
        if (workspace.canForget()) {
            forgetIdleWorkspace(workspace);
        } else publishWorkspaceChanged(workspace);
    }

    private static void requireValidId(String id) {
        if (!MapIds.valid(id)) {
            throw VeiledOperationException.translated("error.veiled.map.id_invalid", id);
        }
    }

    public synchronized void setVerticalTolerance(ServerPlayer admin, EditorTarget target, double tolerance) { geometry.setVerticalTolerance(admin, target, tolerance); }

    public synchronized void setVerticalBounds(ServerPlayer admin, int minY, int maxY) { geometry.setVerticalBounds(admin, minY, maxY); }

    public synchronized void setDaySpawn(ServerPlayer admin, double radius) { geometry.setDaySpawn(admin, radius); }

    public synchronized void setMeetingArea(ServerPlayer admin, double radius) { geometry.setMeetingArea(admin, radius); }

    public synchronized MapDefinition prepareBoundaryMigration(ServerPlayer admin) {
        var current = session(admin);
        current.workspace().requireEditable();
        if (!current.document().persisted()) throw new IllegalArgumentException("Boundary migration requires a persisted source draft");
        requireBoundaryMigrationParticipants(admin, current.workspace());
        var migration = MapDraft.from(current.document().draft().build());
        migration.migrateBoundaryV2();
        return migration.build(Math.incrementExact(current.document().baseMapRevision()));
    }

    public synchronized void applyBoundaryMigration(ServerPlayer admin, UUID attachment, long revision) {
        var current = session(admin);
        if (!current.sessionId().equals(attachment) || current.document().draftRevision() != revision)
            throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");
        requireBoundaryMigrationParticipants(admin, current.workspace());
        mutate(admin, MapDraft::migrateBoundaryV2);
    }

    private static void requireBoundaryMigrationParticipants(ServerPlayer admin, MapEditorWorkspace workspace) {
        for (var participant : workspace.participants()) {
            var player = admin.level().getServer().getPlayerList().getPlayer(participant.administrator());
            if (player == null || !net.methanium.veiled.server.spatial.SpatialBoundaryService.supportsV2(player))
                throw VeiledOperationException.translated("disconnect.veiled.boundary_protocol");
        }
    }

    public synchronized void setDisplayName(ServerPlayer admin, String name) { geometry.setDisplayName(admin, name); }

    public synchronized void setGameDefaults(ServerPlayer admin, GameConfig config) { geometry.setGameDefaults(admin, config); }

    public synchronized void setGameDefault(ServerPlayer admin, String setting, String value) { geometry.setGameDefault(admin, setting, value); }

    public synchronized void setMapRadius(ServerPlayer admin, double radius) { geometry.setMapRadius(admin, radius); }

    public synchronized void setPlayAreaCenter(ServerPlayer admin) { geometry.setPlayAreaCenter(admin); }

    public synchronized int addSlot(ServerPlayer admin) { return geometry.addSlot(admin); }

    public synchronized void removeSlot(ServerPlayer admin, int index) { geometry.removeSlot(admin, index); }

    public synchronized void moveSlot(ServerPlayer admin, int from, int to) { geometry.moveSlot(admin, from, to); }

    public synchronized void setSlotHouse(ServerPlayer admin, int index, double radius) { geometry.setSlotHouse(admin, index, radius); }

    public synchronized void clearSlotHouse(ServerPlayer admin, int index) { geometry.clearSlotHouse(admin, index); }

    public synchronized void setSlotSeat(ServerPlayer admin, int index, double radius) { geometry.setSlotSeat(admin, index, radius); }

    public synchronized void clearSlotSeat(ServerPlayer admin, int index) { geometry.clearSlotSeat(admin, index); }

    public synchronized void addExecutionPosition(ServerPlayer admin, double radius) { geometry.addExecutionPosition(admin, radius); }

    public synchronized void clearExecutionPositions(ServerPlayer admin) { geometry.clearExecutionPositions(admin); }

    public synchronized void setExecutionPosition(ServerPlayer admin, int index, double radius) { geometry.setExecutionPosition(admin, index, radius); }

    public synchronized void removeExecutionPosition(ServerPlayer admin, int index) { geometry.removeExecutionPosition(admin, index); }

    public synchronized void insertSlot(ServerPlayer admin, int index) { geometry.insertSlot(admin, index); }

    public synchronized void swapSlots(ServerPlayer admin, int first, int second) { geometry.swapSlots(admin, first, second); }

    public synchronized void resize(ServerPlayer admin, EditorTarget target, double radius) { geometry.resize(admin, target, radius); }

    public synchronized void rotate(ServerPlayer admin, EditorTarget target, float yaw, float pitch) { geometry.rotate(admin, target, yaw, pitch); }

    public synchronized void moveMarker(ServerPlayer admin, EditorTarget target) { geometry.moveMarker(admin, target); }

    public synchronized void gotoMarker(ServerPlayer admin, EditorTarget target) { geometry.gotoMarker(admin, target); }

    synchronized void mutatePositionalStructure(ServerPlayer admin, Consumer<MapDraft> mutation) {
        MapEditorSession session = session(admin);
        session.workspace().requireEditable();
        if (session.document().mutate(mutation, admin.getName().getString())) {
            session.document().positionalStructureChanged();
            publishChanged(admin.getUUID());
        }
    }

    synchronized void mutate(ServerPlayer admin, Consumer<MapDraft> mutation) {
        MapEditorSession session = session(admin);
        session.workspace().requireEditable();
        boolean changed = session.document().mutate(mutation, admin.getName().getString());
        if (changed) publishChanged(admin.getUUID());
    }

    private void publishChanged(UUID administrator) {
        publishWorkspaceChanged(sessions.get(administrator).workspace());
    }

    synchronized void resendView(UUID administrator, UUID sessionId) {
        var status = status(administrator);
        if (status != null && status.sessionId().equals(sessionId)) notifyChanged(administrator, status);
    }

    public synchronized void publishWorkspaceChanged(MapEditorWorkspace workspace) {
        for (var participant : workspace.participants())
            notifyChanged(participant.administrator(), status(participant.administrator()));
    }

    public synchronized void publishProgress(MapEditorWorkspace workspace) {
        var progress = workspace.progress();
        if (progress == null) return;
        for (var participant : workspace.participants())
            notifySafely("progress", participant.administrator(), () -> listener.progress(participant.administrator(), participant.sessionId(), progress));
    }

    private int firstWorldWork;

    public synchronized void advanceWorldValidation(net.methanium.veiled.infrastructure.world.WorldWorkBudget budget) {
        firstWorldWork = (firstWorldWork + 1) % 3;
        for (int offset = 0; offset < 3 && budget.canProbe(); offset++) {
            switch ((firstWorldWork + offset) % 3) {
                case 0 -> advanceTerrainValidation(budget);
                case 1 -> cartography.advance(budget);
                case 2 -> worldBrush.advance(budget);
            }
        }
    }

    private void advanceTerrainValidation(net.methanium.veiled.infrastructure.world.WorldWorkBudget budget) {
        validationProjection.advanceTerrain(budget, workspace -> {
            workspace.document().refreshPresentation();
            publishWorkspaceChanged(workspace);
        });
    }

    public synchronized void tickWorldBrush() {
        for (var session : sessions.values()) {
            var runtime = session.workspace().runtime();
            if (runtime == null) continue;
            var player = runtime.level().getServer().getPlayerList().getPlayer(session.administrator());
            if (player == null) worldBrush.clear(session.administrator());
            else worldBrush.record(player, session);
        }
    }

    private void notifyOpened(UUID administrator, MapEditorStatus status) {
        var progress = sessions.get(administrator).workspace().progress();
        notifySafely("opened", administrator, () -> listener.opened(administrator, status));
        if (progress != null && progress.outcome() == net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Outcome.RUNNING)
            notifySafely("progress", administrator, () -> listener.progress(administrator, status.sessionId(), progress));
    }

    private void notifyChanged(UUID administrator, MapEditorStatus status) {
        notifySafely("changed", administrator, () -> listener.changed(administrator, status));
    }

    private void notifyClosed(UUID administrator, UUID sessionId) {
        notifySafely("closed", administrator, () -> listener.closed(administrator, sessionId));
    }

    private void notifySafely(String event, UUID administrator, Runnable notification) {
        try {
            notification.run();
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Map editor {} listener notification failed for administrator {}",
                event, administrator, failure);
        }
    }

    MapEditorSession sessionFor(UUID actor) { return sessions.get(actor); }

    MapEditorSession session(ServerPlayer admin) {
        MapEditorSession session = sessions.get(admin.getUUID());
        if (session == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        return session;
    }

    MapDraft draft(ServerPlayer admin) {
        MapDraft draft = editing(admin.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        return draft;
    }
}

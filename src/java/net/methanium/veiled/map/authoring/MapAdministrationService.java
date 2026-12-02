package net.methanium.veiled.map.authoring;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.validation.ValidationReport;

import java.util.UUID;
import java.util.function.BooleanSupplier;

import net.methanium.veiled.game.session.error.GameRuleException;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.config.model.GameConfig;

public final class MapAdministrationService {
    private final MapEditorService editor;
    private final BooleanSupplier waiting;

    public MapAdministrationService(MapEditorService editor, BooleanSupplier waiting) {
        this.editor = editor;
        this.waiting = waiting;
    }

    private void requireWaiting() {
        if (!waiting.getAsBoolean()) throw new GameRuleException("MAP_EDITING_REQUIRES_WAITING");
    }

    public void requireWaitingForAdministration() {
        requireWaiting();
    }

    private MapEditorService editor() {
        requireWaiting();
        return editor;
    }

    public MapDraft create(ServerPlayer admin, String id, double radius) { return editor().createMap(admin, id, radius); }
    public MapDraft create(ServerPlayer admin, String id, String templateId, double radius) {
        return editor().createMap(admin, id, templateId, radius);
    }
    public MapDraft create(ServerPlayer admin, String id, String templateId,
            PlayArea playArea, PositionRegion daySpawn) {
        return editor().createMap(admin, id, templateId, playArea, daySpawn);
    }
    public MapDraft create(ServerPlayer admin, MapDraft draft) { return editor().createMap(admin, draft); }
    public MapDraft create(ServerPlayer admin, String id, String templateId, PlayArea area,
            VerticalPlayBounds bounds, PositionRegion spawn) {
        return editor().createMap(admin, id, templateId, area, bounds, spawn);
    }
    public MapDraft edit(ServerPlayer admin, String id) { return editor().editMap(admin, id); }
    public MapEditorWorkspace workspace(String mapId) { return editor.workspace(mapId); }
    public MapEditorWorkspace reserveWorkspace(MapDefinition definition) { return editor.reserveWorkspace(definition); }
    public void forgetIdleWorkspace(MapEditorWorkspace workspace) { editor.forgetIdleWorkspace(workspace); }
    public java.util.concurrent.CompletableFuture<Void> drainCartography() { return editor.drainCartography(); }
    public MapEditorWorkspace workspace(UUID id) { return editor.workspace(id); }
    public MapEditorWorkspace workspaceFor(UUID administrator) { return editor.workspaceFor(administrator); }
    public void resendView(UUID administrator, UUID sessionId) { editor.resendView(administrator, sessionId); }

    public void requirePathEdit(ServerPlayer admin, long draftRevision, MapEditorAction.PathEdit action) {
        editor.requirePathEdit(admin, draftRevision, action);
    }

    public void pathSourceChanged(String mapId) { editor.pathSourceChanged(mapId); }

    public void publishWorkspaceChanged(MapEditorWorkspace workspace) { editor.publishWorkspaceChanged(workspace); }
    public void publishProgress(MapEditorWorkspace workspace) { editor.publishProgress(workspace); }
    public void acknowledgeCheckpoint(UUID workspaceId, MapRepository.PersistedDefinition receipt, MapDraftState savedState, long worldRevision) {
        editor().acknowledgeCheckpoint(workspaceId, receipt, savedState, worldRevision);
    }
    public void requireCanCreate(ServerPlayer admin, String id) { editor().requireCanCreate(admin, id); }
    public void requireCanEdit(ServerPlayer admin, String id) { editor().requireCanEdit(admin, id); }
    public java.util.concurrent.CompletableFuture<ValidationReport> awaitPublicationTerrain(
            MapEditorWorkspace workspace, MapDefinition definition) {
        return editor().awaitPublicationTerrain(workspace, definition);
    }
    public void requireValidPublication(MapEditorWorkspace workspace, MapDefinition definition,
            ValidationReport cartographyReport, ValidationReport terrainReport) {
        editor().requireValidPublication(workspace, definition, cartographyReport, terrainReport);
    }
    public MapDefinition prepareDraftSave(ServerPlayer admin) { return editor().prepareDraftSave(admin); }
    public MapDefinition prepareDraftSave(MapEditorWorkspace workspace) { return editor.prepareDraftSave(workspace); }
    public void detach(UUID administrator, EditorDetachReason reason) { editor.detach(administrator, reason); }
    public void cancel(ServerPlayer admin) { editor().cancel(admin); }
    public void setDaySpawn(ServerPlayer admin, double radius) { editor().setDaySpawn(admin, radius); }
    public void setMeetingArea(ServerPlayer admin, double radius) { editor().setMeetingArea(admin, radius); }
    public MapDefinition prepareBoundaryMigration(ServerPlayer admin) { return editor().prepareBoundaryMigration(admin); }
    public void applyBoundaryMigration(ServerPlayer admin, UUID attachment, long revision) {
        editor().applyBoundaryMigration(admin, attachment, revision);
    }
    public void setDisplayName(ServerPlayer admin, String name) { editor().setDisplayName(admin, name); }
    public void setGameDefaults(ServerPlayer admin, GameConfig value) { editor().setGameDefaults(admin, value); }
    public void setMapRadius(ServerPlayer admin, double radius) { editor().setMapRadius(admin, radius); }
    public void setPlayAreaCenter(ServerPlayer admin) { editor().setPlayAreaCenter(admin); }
    public int addSlot(ServerPlayer admin) { return editor().addSlot(admin); }
    public void removeSlot(ServerPlayer admin, int index) { editor().removeSlot(admin, index); }
    public void moveSlot(ServerPlayer admin, int from, int to) { editor().moveSlot(admin, from, to); }
    public void setSlotHouse(ServerPlayer admin, int index, double radius) { editor().setSlotHouse(admin, index, radius); }
    public void clearSlotHouse(ServerPlayer admin, int index) { editor().clearSlotHouse(admin, index); }
    public void setSlotSeat(ServerPlayer admin, int index, double radius) { editor().setSlotSeat(admin, index, radius); }
    public void clearSlotSeat(ServerPlayer admin, int index) { editor().clearSlotSeat(admin, index); }
    public void undo(ServerPlayer admin) { editor().undo(admin); }
    public void redo(ServerPlayer admin) { editor().redo(admin); }
    public void addExecutionPosition(ServerPlayer admin, double radius) { editor().addExecutionPosition(admin, radius); }
    public void clearExecutionPositions(ServerPlayer admin) { editor().clearExecutionPositions(admin); }
    public void setExecutionPosition(ServerPlayer admin, int index, double radius) { editor().setExecutionPosition(admin, index, radius); }
    public void removeExecutionPosition(ServerPlayer admin, int index) { editor().removeExecutionPosition(admin, index); }
    public void insertSlot(ServerPlayer admin, int index) { editor().insertSlot(admin, index); }
    public void swapSlots(ServerPlayer admin, int first, int second) { editor().swapSlots(admin, first, second); }
    public void resize(ServerPlayer admin, EditorTarget target, double radius) { editor().resize(admin, target, radius); }
    public void rotate(ServerPlayer admin, EditorTarget target, float yaw, float pitch) { editor().rotate(admin, target, yaw, pitch); }
    public void moveMarker(ServerPlayer admin, EditorTarget target) { editor().moveMarker(admin, target); }
    public void gotoMarker(ServerPlayer admin, EditorTarget target) { editor().gotoMarker(admin, target); }
    public void applyAction(ServerPlayer admin, UUID sessionId, long observedRevision, MapEditorAction action) {
        editor().applyAction(admin, sessionId, observedRevision, action);
    }
    public static boolean requiresCartographyWork(MapEditorAction action) {
        return MapEditorCartographyCommands.requiresWork(action);
    }
    public java.util.concurrent.CompletableFuture<MapEditorService.CartographyCommit> transformCartography(ServerPlayer admin, UUID sessionId,
            long observedRevision, MapEditorAction action, net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor worker) {
        return editor().transformCartography(admin, sessionId, observedRevision, action, worker);
    }
    public void setVerticalTolerance(ServerPlayer admin, EditorTarget target, double tolerance) {
        editor().setVerticalTolerance(admin, target, tolerance);
    }
    public void advanceWorldValidation(net.methanium.veiled.infrastructure.world.WorldWorkBudget budget) {
        editor.advanceWorldValidation(budget);
    }
    public void tickWorldBrush() { editor.tickWorldBrush(); }

    public MapDraft draft(UUID administrator) {
        return findDraft(administrator);
    }

    public MapDraft findDraft(UUID administrator) {
        return editor.editing(administrator);
    }

    public boolean hasActiveSession(UUID administrator) {
        return editor.hasActiveSession(administrator);
    }

    public MapEditorStatus status(UUID administrator) {
        return editor.status(administrator);
    }

    public java.util.concurrent.CompletableFuture<ValidationReport> validateDraftReport(ServerPlayer admin) {
        return editor().validationReport(admin);
    }

    public void abandon(UUID administrator) {
        requireWaiting();
        editor().abandon(administrator);
    }

    public void abandonStaleSession(UUID administrator) {
        editor.abandon(administrator);
    }

    public boolean hasActiveSessions() {
        return editor.hasActiveSessions();
    }

    public boolean hasActiveSessionFor(String mapId) {
        return editor.hasActiveSessionFor(mapId);
    }
}

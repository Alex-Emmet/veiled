package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigValidator;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationReport;
import net.methanium.veiled.server.VeiledOperationException;

public final class MapEditorService {
    private final Map<UUID, MapEditorSession> sessions = new HashMap<>();
    private final Map<String, UUID> owners = new HashMap<>();
    private final Map<UUID, net.methanium.veiled.map.validation.ValidationReport> publishedValidation = new HashMap<>();
    private final MapRepository maps;
    private final EditorRuntimeRegistry editorWorlds;
    private final MapEditorListener listener;

    public MapEditorService(MapRepository maps, EditorRuntimeRegistry editorWorlds) {
        this(maps, editorWorlds, MapEditorListener.NO_OP);
    }

    public MapEditorService(MapRepository maps, EditorRuntimeRegistry editorWorlds,
            MapEditorListener listener) {
        this.maps = maps;
        this.editorWorlds = editorWorlds;
        this.listener = listener;
    }

    public synchronized void requireCanCreate(ServerPlayer admin, String id) {
        requireValidId(id);
        if (sessions.containsKey(admin.getUUID())) throw VeiledOperationException.translated("error.veiled.map.already_editing");
        if (maps.getEditable(id) != null || maps.getLegacy(id) != null) {
            throw new IllegalArgumentException("Map already exists: " + id);
        }
        refuseConcurrent(admin, id);
    }

    public synchronized void requireCanEdit(ServerPlayer admin, String id) {
        requireValidId(id);
        if (sessions.containsKey(admin.getUUID())) throw VeiledOperationException.translated("error.veiled.map.already_editing");
        if (maps.getEditable(id) == null) throw new IllegalArgumentException("Unknown map: " + id);
        refuseConcurrent(admin, id);
    }

    public synchronized MapDraft editing(UUID administrator) {
        MapEditorSession session = sessions.get(administrator);
        return session == null ? null : session.draft();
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
            CircularPlayArea playArea, PositionRegion daySpawn) {
        requireCanCreate(admin, id);
        return createMap(admin, new MapDraft(id, id, templateId, playArea, daySpawn));
    }

    public synchronized MapDraft createMap(ServerPlayer admin, MapDraft draft) {
        requireCanCreate(admin, draft.id());
        String id = draft.id();
        sessions.put(admin.getUUID(), new MapEditorSession(admin.getUUID(), draft, 0L, false));
        owners.put(id, admin.getUUID());
        notifyOpened(admin.getUUID(), status(admin.getUUID()));
        return draft;
    }

    public synchronized MapDraft createMap(ServerPlayer admin, String id, String templateId,
            CircularPlayArea playArea, VerticalPlayBounds bounds, PositionRegion spawn) {
        MapDraft draft = new MapDraft(id, id, templateId, playArea, spawn);
        draft.setVerticalBounds(bounds);
        return createMap(admin, draft);
    }

    public synchronized MapDraft editMap(ServerPlayer admin, String id) {
        requireCanEdit(admin, id);
        MapDefinition map = maps.getEditable(id);
        MapDraft draft = MapDraft.from(map);
        var level = editorWorlds.require(admin.getUUID()).level();
        draft.setVerticalBounds(draft.verticalBounds().clampedTo(level.getMinY(), level.getMaxY()));
        sessions.put(admin.getUUID(), new MapEditorSession(admin.getUUID(), draft, map.revision(), true));
        owners.put(id, admin.getUUID());
        notifyOpened(admin.getUUID(), status(admin.getUUID()));
        return draft;
    }

    public synchronized void cancel(ServerPlayer admin) {
        MapEditorSession session = sessions.remove(admin.getUUID());
        if (session != null) {
            owners.remove(session.draft().id(), admin.getUUID());
            notifyClosed(admin.getUUID(), session.sessionId());
        }
    }

    public synchronized MapDefinition prepareSave(ServerPlayer admin) {
        MapDefinition map = prepareDraftSave(admin);
        var report = validation(map, admin.getUUID());
        if (!report.valid()) {
            throw VeiledOperationException.translatedSummary("error.veiled.map.publish_blocked", blockingMessages(report));
        }
        return map;
    }

    private static List<Component> blockingMessages(ValidationReport report) {
        return report.issues().stream().filter(issue -> issue.severity() == IssueSeverity.ERROR)
            .map(issue -> (Component) Component.translatable(issue.translationKey(), issue.arguments().toArray()))
            .toList();
    }

    public synchronized MapDefinition prepareDraftSave(ServerPlayer admin) {
        MapEditorSession session = session(admin);
        MapDraft draft = session.draft();
        MapDefinition current = maps.getEditable(draft.id());
        if (session.persisted() && (current == null || current.revision() != session.baseMapRevision())) {
            throw VeiledOperationException.translated("error.veiled.map.changed_since_edit_start");
        }
        MapDefinition map = draft.build(session.persisted() ? session.baseMapRevision() + 1L : 1L);
        if (maps.templateUsedByOtherMap(map.worldTemplateId(), map.id())) {
            throw VeiledOperationException.translated("error.veiled.map.template_shared");
        }
        return map;
    }

    public synchronized void commitSave(ServerPlayer admin, MapDefinition map) {
        MapEditorSession session = sessions.get(admin.getUUID());
        if (session == null || !session.draft().id().equals(map.id())) {
            throw new IllegalStateException("Definition does not belong to editor session");
        }
        maps.save(map);
        sessions.remove(admin.getUUID());
        owners.remove(map.id(), admin.getUUID());
        notifyClosed(admin.getUUID(), session.sessionId());
    }

    public synchronized void commitCheckpoint(ServerPlayer admin, MapDefinition map) {
        commitCheckpoint(admin, map, false);
    }

    public synchronized void commitCheckpoint(ServerPlayer admin, MapDefinition map, boolean draft) {
        MapEditorSession session = session(admin);
        if (!session.draft().id().equals(map.id())) {
            throw new IllegalStateException("Definition does not belong to editor session");
        }
        if (draft) maps.saveDraft(map);
        else maps.save(map);
        session.markSaved(map.revision());
        publishChanged(admin.getUUID());
    }

    public synchronized void save(ServerPlayer admin) {
        commitSave(admin, prepareSave(admin));
    }

    public synchronized boolean hasActiveSessions() { return !sessions.isEmpty(); }

    public synchronized boolean hasActiveSessionFor(String mapId) { return owners.containsKey(mapId); }

    public synchronized void undo(ServerPlayer admin) {
        if (!session(admin).undo()) throw VeiledOperationException.translated("error.veiled.map.nothing_to_undo");
        publishChanged(admin.getUUID());
    }

    public synchronized void redo(ServerPlayer admin) {
        if (!session(admin).redo()) throw VeiledOperationException.translated("error.veiled.map.nothing_to_redo");
        publishChanged(admin.getUUID());
    }

    public synchronized MapEditorStatus status(UUID administrator) {
        MapEditorSession session = sessions.get(administrator);
        if (session == null) return null;
        MapDefinition definition = session.draft().build();
        return new MapEditorStatus(administrator, session.sessionId(), session.draftRevision(), session.viewRevision(),
            session.dirty(), session.canUndo(), session.canRedo(), definition, validation(definition, administrator));
    }

    public synchronized void applyAction(ServerPlayer admin, UUID sessionId,
            long observedRevision, MapEditorAction action) {
        MapEditorSession current = session(admin);
        if (!current.sessionId().equals(sessionId)) {
            throw VeiledOperationException.translated("error.veiled.map.editor_session_inactive");
        }
        if (!(action instanceof MapEditorAction.Goto) && observedRevision != current.draftRevision()) {
            throw VeiledOperationException.translated("error.veiled.map.editor_action_stale");
        }
        switch (action) {
            case MapEditorAction.Place value -> place(admin, value.target());
            case MapEditorAction.Clear value -> clearTarget(admin, value.target());
            case MapEditorAction.Goto value -> gotoMarker(admin, value.target());
            case MapEditorAction.Resize value -> resize(admin, value.target(), value.radius());
            case MapEditorAction.SetVerticalTolerance value -> setVerticalTolerance(admin, value.target(), value.tolerance());
            case MapEditorAction.Rotate value -> rotate(admin, value.target(), value.yaw(), value.pitch());
            case MapEditorAction.Undo ignored -> undo(admin);
            case MapEditorAction.Redo ignored -> redo(admin);
            case MapEditorAction.AddSlot ignored -> addSlot(admin);
            case MapEditorAction.InsertSlot value -> insertSlot(admin, value.index());
            case MapEditorAction.RemoveSlot value -> removeSlot(admin, value.index());
            case MapEditorAction.MoveSlot value -> moveSlot(admin, value.from(), value.to());
            case MapEditorAction.SwapSlots value -> swapSlots(admin, value.first(), value.second());
            case MapEditorAction.AddExecution value -> addExecutionPosition(admin, value.radius());
            case MapEditorAction.RemoveExecution value -> removeExecutionPosition(admin, value.index());
            case MapEditorAction.SetPlayAreaRadius value -> setMapRadius(admin, value.radius());
            case MapEditorAction.SetPlayAreaCenter ignored -> setPlayAreaCenter(admin);
            case MapEditorAction.SetVerticalBounds value -> setVerticalBounds(admin, value.minY(), value.maxY());
            case MapEditorAction.SetDisplayName value -> setDisplayName(admin, value.name());
            case MapEditorAction.SetGameDefault value -> setGameDefault(admin, value.setting(), value.value());
            case MapEditorAction.Save ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.SaveDraft ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.SaveAndExit ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.Cancel ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.InspectAcoustic ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.FitVerticalBounds ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
        }
    }

    public synchronized void setVerticalTolerance(ServerPlayer admin, EditorTarget target, double tolerance) {
        if (!Double.isFinite(tolerance) || tolerance <= 0) {
            throw new IllegalArgumentException("Vertical tolerance must be positive and finite.");
        }
        PositionRegion old = requireTarget(admin, target);
        mutate(admin, draft -> EditorTargets.set(draft, target,
            new PositionRegion(new PositionTarget(old.anchor(), old.radius(), tolerance))));
    }

    public synchronized void setVerticalBounds(ServerPlayer admin, int minY, int maxY) {
        editorWorlds.requireCurrent(admin);
        if (minY < admin.level().getMinY() || maxY > admin.level().getMaxY() || maxY < minY) {
            throw new IllegalArgumentException("Invalid vertical map bounds");
        }
        mutate(admin, draft -> draft.setVerticalBounds(new VerticalPlayBounds(minY, maxY)));
    }

    private void place(ServerPlayer admin, EditorTarget target) {
        editorWorlds.requireCurrent(admin);
        PositionRegion old = EditorTargets.get(draft(admin), target);
        PositionRegion placed = old == null ? fromPlayer(admin, 1.5)
            : new PositionRegion(new PositionTarget(
                new PositionAnchor(admin.getX(), admin.getY(), admin.getZ(), old.yaw(), old.pitch()),
                old.radius(), old.target().verticalTolerance()));
        mutate(admin, draft -> {
            EditorTargets.set(draft, target, placed);
            draft.expandVerticalBoundsFor(placed);
        });
    }

    private void clearTarget(ServerPlayer admin, EditorTarget target) {
        EditorTargets.get(draft(admin), target);
        mutate(admin, value -> EditorTargets.set(value, target, null));
    }

    private PositionRegion requireTarget(ServerPlayer admin, EditorTarget target) {
        MapDraft value = draft(admin);
        PositionRegion region = EditorTargets.get(value, target);
        if (region == null) throw VeiledOperationException.translated("error.veiled.map.target_not_placed", target.validationPath());
        return region;
    }

    public synchronized net.methanium.veiled.map.validation.ValidationReport validationReport(ServerPlayer admin) {
        MapDraft draft = editing(admin.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        var report = validation(draft.build(), admin.getUUID());
        publishChanged(admin.getUUID());
        return report;
    }

    private net.methanium.veiled.map.validation.ValidationReport validation(MapDefinition definition, UUID administrator) {
        var issues = new java.util.ArrayList<>(maps.validateDefinition(definition).issues());
        RuntimeMap runtime = editorWorlds.get(administrator);
        if (runtime != null) issues.addAll(new net.methanium.veiled.map.validation.MapWorldValidator().validate(definition, runtime.level()).issues());
        return new net.methanium.veiled.map.validation.ValidationReport(issues);
    }

    public synchronized void abandon(UUID administrator) {
        MapEditorSession session = sessions.remove(administrator);
        if (session != null) {
            owners.remove(session.draft().id(), administrator);
            notifyClosed(administrator, session.sessionId());
        }
    }

    private void refuseConcurrent(ServerPlayer admin, String id) {
        UUID owner = owners.get(id);
        if (owner != null && !owner.equals(admin.getUUID())) throw VeiledOperationException.translated("error.veiled.map.already_edited");
    }

    private static void requireValidId(String id) {
        if (id == null || !id.matches("[a-z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid map ID '" + id
                + "'. Use lowercase letters, numbers, underscores, or hyphens.");
        }
    }

    public synchronized void setDaySpawn(ServerPlayer admin, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.setDaySpawn(placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void setMeetingArea(ServerPlayer admin, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.setMeetingArea(placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void setDisplayName(ServerPlayer admin, String name) { mutate(admin, draft -> draft.setDisplayName(name)); }
    public synchronized void setGameDefaults(ServerPlayer admin, GameConfig config) {
        GameConfigValidator.validate(config);
        mutate(admin, draft -> draft.setGameDefaults(config));
    }
    public synchronized void setGameDefault(ServerPlayer admin, String setting, String value) {
        var definition = net.methanium.veiled.config.GameSettingCatalog.require(setting);
        setGameDefaults(admin, definition.set(draft(admin).gameDefaults(), value));
    }
    public synchronized void setMapRadius(ServerPlayer admin, double radius) {
        if (!Double.isFinite(radius) || radius < 0.1) {
            throw new IllegalArgumentException("Play area radius must be at least 0.1 and finite.");
        }
        if (draft(admin).playArea() == null) editorWorlds.requireCurrent(admin);
        mutate(admin, draft -> {
            CircularPlayArea area = draft.playArea();
            draft.setPlayArea(new CircularPlayArea(area == null ? admin.getX() : area.centerX(),
                area == null ? admin.getZ() : area.centerZ(), radius));
        });
    }
    public synchronized void setPlayAreaCenter(ServerPlayer admin) {
        editorWorlds.requireCurrent(admin);
        MapDraft draft = draft(admin);
        CircularPlayArea area = draft.playArea();
        if (area == null) throw VeiledOperationException.translated("error.veiled.map.set_play_area_first");
        mutate(admin, value -> value.setPlayArea(new CircularPlayArea(admin.getX(), admin.getZ(), area.radius())));
    }
    public synchronized int addSlot(ServerPlayer admin) {
        MapDraft draft = draft(admin);
        if (session(admin).mutate(MapDraft::addPlayerSlot)) {
            publishChanged(admin.getUUID());
        }
        return draft.playerSlots().size() - 1;
    }
    public synchronized void removeSlot(ServerPlayer admin, int index) {
        mutate(admin, draft -> draft.removePlayerSlot(index));
    }
    public synchronized void moveSlot(ServerPlayer admin, int from, int to) {
        mutate(admin, draft -> draft.moveSlot(from, to));
    }
    public synchronized void setSlotHouse(ServerPlayer admin, int index, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.setSlotHouse(index, placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void clearSlotHouse(ServerPlayer admin, int index) { mutate(admin, draft -> draft.setSlotHouse(index, null)); }
    public synchronized void setSlotSeat(ServerPlayer admin, int index, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.setSlotMeetingSeat(index, placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void clearSlotSeat(ServerPlayer admin, int index) { mutate(admin, draft -> draft.setSlotMeetingSeat(index, null)); }
    public synchronized void addExecutionPosition(ServerPlayer admin, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.addExecutionPosition(placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void clearExecutionPositions(ServerPlayer admin) {
        mutate(admin, MapDraft::clearExecutionPositions);
    }
    public synchronized void setExecutionPosition(ServerPlayer admin, int index, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.setExecutionPosition(index, placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void removeExecutionPosition(ServerPlayer admin, int index) {
        mutate(admin, draft -> draft.removeExecutionPosition(index));
    }

    public synchronized void insertSlot(ServerPlayer admin, int index) {
        mutate(admin, draft -> draft.insertPlayerSlot(index));
    }
    public synchronized void swapSlots(ServerPlayer admin, int first, int second) {
        mutate(admin, draft -> draft.swapPlayerSlots(first, second));
    }

    public synchronized void resize(ServerPlayer admin, EditorTarget target, double radius) {
        PositionRegion old = requireTarget(admin, target);
        mutate(admin, draft -> EditorTargets.set(draft, target, new PositionRegion(new PositionTarget(old.anchor(), radius, old.target().verticalTolerance()))));
    }

    public synchronized void rotate(ServerPlayer admin, EditorTarget target, float yaw, float pitch) {
        PositionRegion old = requireTarget(admin, target);
        if (pitch < -90 || pitch > 90) throw new IllegalArgumentException("Pitch must be between -90 and 90");
        mutate(admin, draft -> EditorTargets.set(draft, target, new PositionRegion(new PositionTarget(
            new PositionAnchor(old.x(), old.y(), old.z(), yaw, pitch), old.radius(), old.target().verticalTolerance()))));
    }

    public synchronized void moveMarker(ServerPlayer admin, EditorTarget target) {
        editorWorlds.requireCurrent(admin);
        PositionRegion old = requireTarget(admin, target);
        PositionAnchor anchor = new PositionAnchor(admin.getX(), admin.getY(), admin.getZ(), old.yaw(), old.pitch());
        PositionRegion placed = new PositionRegion(new PositionTarget(anchor, old.radius(), old.target().verticalTolerance()));
        mutate(admin, draft -> {
            EditorTargets.set(draft, target, placed);
            draft.expandVerticalBoundsFor(placed);
        });
    }

    public synchronized void gotoMarker(ServerPlayer admin, EditorTarget target) {
        PositionRegion region = requireTarget(admin, target);
        net.methanium.veiled.server.MinecraftPlayerAdapter.teleport(admin, editorWorlds.require(admin.getUUID()).level(), region);
    }

    private void mutate(ServerPlayer admin, Consumer<MapDraft> mutation) {
        MapEditorSession session = session(admin);
        boolean changed = session.mutate(mutation);
        if (changed) publishChanged(admin.getUUID());
    }

    private void publishChanged(UUID administrator) {
        notifyChanged(administrator, status(administrator));
    }

    public synchronized void refreshWorldValidation() {
        for (var entry : sessions.entrySet()) {
            if (editorWorlds.get(entry.getKey()) == null) continue;
            var current = validation(entry.getValue().draft().build(), entry.getKey());
            var previous = publishedValidation.get(entry.getKey());
            if (previous == null || !previous.issues().equals(current.issues())) {
                entry.getValue().refreshPresentation();
                publishChanged(entry.getKey());
            }
        }
    }

    private void notifyOpened(UUID administrator, MapEditorStatus status) {
        publishedValidation.put(administrator, status.validation());
        notifySafely("opened", administrator, () -> listener.opened(administrator, status));
    }

    private void notifyChanged(UUID administrator, MapEditorStatus status) {
        publishedValidation.put(administrator, status.validation());
        notifySafely("changed", administrator, () -> listener.changed(administrator, status));
    }

    private void notifyClosed(UUID administrator, UUID sessionId) {
        publishedValidation.remove(administrator);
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

    private MapEditorSession session(ServerPlayer admin) {
        MapEditorSession session = sessions.get(admin.getUUID());
        if (session == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        return session;
    }

    private MapDraft draft(ServerPlayer admin) {
        MapDraft draft = editing(admin.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        return draft;
    }

    private PositionRegion fromPlayer(ServerPlayer player, double radius) {
        editorWorlds.requireCurrent(player);
        return new PositionRegion(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(), radius);
    }
}

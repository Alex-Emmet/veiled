package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigValidator;
import net.methanium.veiled.server.VeiledOperationException;

public final class MapEditorService {
    private final Map<UUID, MapEditorSession> sessions = new HashMap<>();
    private final Map<String, UUID> owners = new HashMap<>();
    private final Map<UUID, EditorMarker> selected = new HashMap<>();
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
        if (sessions.containsKey(admin.getUUID())) throw new VeiledOperationException("You are already editing a map.");
        if (maps.get(id) != null || maps.getLegacy(id) != null) {
            throw new IllegalArgumentException("Map already exists: " + id);
        }
        refuseConcurrent(admin, id);
    }

    public synchronized void requireCanEdit(ServerPlayer admin, String id) {
        if (sessions.containsKey(admin.getUUID())) throw new VeiledOperationException("You are already editing a map.");
        if (maps.get(id) == null) throw new IllegalArgumentException("Unknown map: " + id);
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
        sessions.put(admin.getUUID(), new MapEditorSession(admin.getUUID(), draft));
        owners.put(id, admin.getUUID());
        notifyOpened(admin.getUUID(), status(admin.getUUID()));
        return draft;
    }

    public synchronized MapDraft editMap(ServerPlayer admin, String id) {
        requireCanEdit(admin, id);
        MapDefinition map = maps.get(id);
        MapDraft draft = MapDraft.from(map);
        sessions.put(admin.getUUID(), new MapEditorSession(admin.getUUID(), draft));
        owners.put(id, admin.getUUID());
        notifyOpened(admin.getUUID(), status(admin.getUUID()));
        return draft;
    }

    public synchronized void cancel(ServerPlayer admin) {
        selected.remove(admin.getUUID());
        MapEditorSession session = sessions.remove(admin.getUUID());
        if (session != null) {
            owners.remove(session.draft().id(), admin.getUUID());
            notifyClosed(admin.getUUID(), session.sessionId());
        }
    }

    public synchronized MapDefinition prepareSave(ServerPlayer admin) {
        MapDraft draft = editing(admin.getUUID());
        if (draft == null) throw new VeiledOperationException("No map edit in progress.");
        MapDefinition map = draft.build();
        MapDefinition current = maps.get(draft.id());
        if (!draft.newMap() && (current == null || current.revision() != draft.baseRevision())) {
            throw new VeiledOperationException("Map changed since editing began. Close the editor and reopen the map.");
        }
        map = draft.build(draft.newMap() ? 1L : draft.baseRevision() + 1L);
        if (maps.templateUsedByOtherMap(map.worldTemplateId(), map.id())) {
            throw new IllegalArgumentException("Template is already used by another map");
        }
        var report = validation(map, admin.getUUID());
        if (!report.valid()) throw new IllegalArgumentException(
            "Cannot save map: " + report.issues().stream().map(issue -> issue.message()).toList());
        return map;
    }

    public synchronized void commitSave(ServerPlayer admin, MapDefinition map) {
        selected.remove(admin.getUUID());
        MapEditorSession session = sessions.get(admin.getUUID());
        if (session == null || !session.draft().id().equals(map.id())) {
            throw new IllegalStateException("Definition does not belong to editor session");
        }
        maps.save(map);
        sessions.remove(admin.getUUID());
        owners.remove(map.id(), admin.getUUID());
        notifyClosed(admin.getUUID(), session.sessionId());
    }

    public synchronized void save(ServerPlayer admin) {
        commitSave(admin, prepareSave(admin));
    }

    public synchronized boolean hasActiveSessions() { return !sessions.isEmpty(); }

    public synchronized boolean hasActiveSessionFor(String mapId) { return owners.containsKey(mapId); }

    public synchronized void undo(ServerPlayer admin) {
        if (!session(admin).undo()) throw new VeiledOperationException("Nothing to undo.");
        selected.remove(admin.getUUID());
        publishChanged(admin.getUUID());
    }

    public synchronized void redo(ServerPlayer admin) {
        if (!session(admin).redo()) throw new VeiledOperationException("Nothing to redo.");
        selected.remove(admin.getUUID());
        publishChanged(admin.getUUID());
    }

    public synchronized MapEditorStatus status(UUID administrator) {
        MapEditorSession session = sessions.get(administrator);
        if (session == null) return null;
        MapDefinition definition = session.draft().build();
        return new MapEditorStatus(administrator, session.sessionId(), session.editorRevision(),
            session.dirty(), session.canUndo(), session.canRedo(), definition,
            validation(definition, administrator), selected.containsKey(administrator) ? selected.get(administrator).path() : "");
    }

    public synchronized net.methanium.veiled.map.validation.ValidationReport validationReport(ServerPlayer admin) {
        MapDraft draft = editing(admin.getUUID());
        if (draft == null) throw new VeiledOperationException("No map edit in progress.");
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
        selected.remove(administrator);
        MapEditorSession session = sessions.remove(administrator);
        if (session != null) {
            owners.remove(session.draft().id(), administrator);
            notifyClosed(administrator, session.sessionId());
        }
    }

    private void refuseConcurrent(ServerPlayer admin, String id) {
        UUID owner = owners.get(id);
        if (owner != null && !owner.equals(admin.getUUID())) throw new VeiledOperationException("Map is already being edited.");
    }

    public synchronized void setDaySpawn(ServerPlayer admin, double radius) { mutate(admin, draft -> draft.setDaySpawn(fromPlayer(admin, radius))); }
    public synchronized void setMeetingArea(ServerPlayer admin, double radius) { mutate(admin, draft -> draft.setMeetingArea(fromPlayer(admin, radius))); }
    public synchronized void setDisplayName(ServerPlayer admin, String name) { mutate(admin, draft -> draft.setDisplayName(name)); }
    public synchronized void setGameDefaults(ServerPlayer admin, GameConfig config) {
        GameConfigValidator.validate(config);
        mutate(admin, draft -> draft.setGameDefaults(config));
    }
    public synchronized void setMapRadius(ServerPlayer admin, double radius) {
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
        if (area == null) throw new VeiledOperationException("Set the play-area radius before moving its center.");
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
        mutate(admin, draft -> { draft.removePlayerSlot(index); selected.remove(admin.getUUID()); });
    }
    public synchronized void moveSlot(ServerPlayer admin, int from, int to) {
        mutate(admin, draft -> { draft.moveSlot(from, to); selected.remove(admin.getUUID()); });
    }
    public synchronized void setSlotHouse(ServerPlayer admin, int index, double radius) {
        mutate(admin, draft -> draft.setSlotHouse(index, fromPlayer(admin, radius)));
    }
    public synchronized void clearSlotHouse(ServerPlayer admin, int index) { mutate(admin, draft -> draft.setSlotHouse(index, null)); }
    public synchronized void setSlotSeat(ServerPlayer admin, int index, double radius) {
        mutate(admin, draft -> draft.setSlotMeetingSeat(index, fromPlayer(admin, radius)));
    }
    public synchronized void clearSlotSeat(ServerPlayer admin, int index) { mutate(admin, draft -> draft.setSlotMeetingSeat(index, null)); }
    public synchronized void addExecutionPosition(ServerPlayer admin, double radius) { mutate(admin, draft -> draft.addExecutionPosition(fromPlayer(admin, radius))); }
    public synchronized void clearExecutionPositions(ServerPlayer admin) {
        mutate(admin, draft -> { draft.clearExecutionPositions(); selected.remove(admin.getUUID()); });
    }
    public synchronized void setExecutionPosition(ServerPlayer admin, int index, double radius) {
        mutate(admin, draft -> draft.setExecutionPosition(index, fromPlayer(admin, radius)));
    }
    public synchronized void removeExecutionPosition(ServerPlayer admin, int index) {
        mutate(admin, draft -> { draft.removeExecutionPosition(index); selected.remove(admin.getUUID()); });
    }

    public synchronized void insertSlot(ServerPlayer admin, int index) {
        mutate(admin, draft -> { draft.insertPlayerSlot(index); selected.remove(admin.getUUID()); });
    }
    public synchronized void swapSlots(ServerPlayer admin, int first, int second) {
        mutate(admin, draft -> { draft.swapPlayerSlots(first, second); selected.remove(admin.getUUID()); });
    }

    public synchronized void resize(ServerPlayer admin, EditorMarker marker, double radius) {
        PositionRegion old = requireMarker(admin, marker);
        mutate(admin, draft -> marker.set(draft, new PositionRegion(new PositionTarget(old.anchor(), radius, old.target().verticalTolerance()))));
    }

    public synchronized void rotate(ServerPlayer admin, EditorMarker marker, float yaw, float pitch) {
        PositionRegion old = requireMarker(admin, marker);
        if (pitch < -90 || pitch > 90) throw new IllegalArgumentException("Pitch must be between -90 and 90");
        mutate(admin, draft -> marker.set(draft, new PositionRegion(new PositionTarget(
            new PositionAnchor(old.x(), old.y(), old.z(), yaw, pitch), old.radius(), old.target().verticalTolerance()))));
    }

    public synchronized void moveMarker(ServerPlayer admin, EditorMarker marker) {
        editorWorlds.requireCurrent(admin);
        PositionRegion old = requireMarker(admin, marker);
        PositionAnchor anchor = new PositionAnchor(admin.getX(), admin.getY(), admin.getZ(), old.yaw(), old.pitch());
        mutate(admin, draft -> marker.set(draft, new PositionRegion(new PositionTarget(anchor, old.radius(), old.target().verticalTolerance()))));
    }

    public synchronized void gotoMarker(ServerPlayer admin, EditorMarker marker) {
        PositionRegion region = requireMarker(admin, marker);
        net.methanium.veiled.server.MinecraftPlayerAdapter.teleport(admin, editorWorlds.require(admin.getUUID()).level(), region);
    }

    public synchronized void select(ServerPlayer admin, EditorMarker marker) {
        marker.get(draft(admin));
        selected.put(admin.getUUID(), marker);
        session(admin).refreshPresentation();
        publishChanged(admin.getUUID());
    }

    public synchronized void deselect(ServerPlayer admin) {
        selected.remove(admin.getUUID());
        session(admin).refreshPresentation();
        publishChanged(admin.getUUID());
    }

    public synchronized void placeSelected(ServerPlayer admin) {
        EditorMarker marker = selected.get(admin.getUUID());
        if (marker == null) throw new VeiledOperationException("Select a marker with /veiled map edit select first.");
        PositionRegion old = marker.get(draft(admin));
        if (old == null) mutate(admin, draft -> marker.set(draft, fromPlayer(admin, 1.5)));
        else moveMarker(admin, marker);
    }

    private PositionRegion requireMarker(ServerPlayer admin, EditorMarker marker) {
        PositionRegion region = marker.get(draft(admin));
        if (region == null) throw new VeiledOperationException("Marker has not been placed: " + marker.path());
        return region;
    }

    private void mutate(ServerPlayer admin, Consumer<MapDraft> mutation) {
        MapEditorSession session = session(admin);
        EditorMarker previousSelection = selected.get(admin.getUUID());
        boolean changed = session.mutate(mutation);
        boolean selectionChanged = !java.util.Objects.equals(previousSelection, selected.get(admin.getUUID()));
        if (!changed && selectionChanged) session.refreshPresentation();
        if (changed || selectionChanged) publishChanged(admin.getUUID());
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
        if (session == null) throw new VeiledOperationException("No map edit in progress.");
        return session;
    }

    private MapDraft draft(ServerPlayer admin) {
        MapDraft draft = editing(admin.getUUID());
        if (draft == null) throw new VeiledOperationException("No map edit in progress.");
        return draft;
    }

    private PositionRegion fromPlayer(ServerPlayer player, double radius) {
        editorWorlds.requireCurrent(player);
        return new PositionRegion(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(), radius);
    }
}

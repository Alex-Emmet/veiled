package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;

public final class MapEditorService {
    private final Map<UUID, MapDraft> sessions = new HashMap<>();
    private final Map<String, UUID> owners = new HashMap<>();
    private final MapRepository maps;

    public MapEditorService(MapRepository maps) {
        this.maps = maps;
    }

    public synchronized MapDraft editing(UUID administrator) { return sessions.get(administrator); }

    public synchronized MapDraft createMap(ServerPlayer admin, String id, double radius) {
        if (sessions.containsKey(admin.getUUID())) throw new IllegalStateException("You are already editing a map.");
        if (maps.get(id) != null) throw new IllegalArgumentException("Map already exists: " + id);
        refuseConcurrent(admin, id);
        MapDraft draft = new MapDraft(id, id, admin.level().dimension().identifier().toString(),
            new CircularPlayArea(admin.getX(), admin.getZ(), radius));
        sessions.put(admin.getUUID(), draft);
        owners.put(id, admin.getUUID());
        return draft;
    }

    public synchronized MapDraft editMap(ServerPlayer admin, String id) {
        if (sessions.containsKey(admin.getUUID())) throw new IllegalStateException("You are already editing a map.");
        MapDefinition map = maps.get(id);
        if (map == null) throw new IllegalArgumentException("Unknown map: " + id);
        refuseConcurrent(admin, id);
        MapDraft draft = MapDraft.from(map);
        sessions.put(admin.getUUID(), draft);
        owners.put(id, admin.getUUID());
        return draft;
    }

    public synchronized void cancel(ServerPlayer admin) {
        MapDraft draft = sessions.remove(admin.getUUID());
        if (draft != null) owners.remove(draft.id(), admin.getUUID());
    }

    public synchronized void save(ServerPlayer admin) {
        MapDraft draft = sessions.get(admin.getUUID());
        if (draft == null) throw new IllegalStateException("No map edit in progress");
        MapDefinition map = draft.build();
        MapDefinition current = maps.get(draft.id());
        if (!draft.newMap() && (current == null || current.revision() != draft.baseRevision())) {
            throw new IllegalStateException("Map changed since editing began");
        }
        map = draft.build(draft.newMap() ? 1L : draft.baseRevision() + 1L);
        List<String> errors = new MapValidator().validateDefinition(map);
        if (!errors.isEmpty()) throw new IllegalArgumentException(
            "Cannot save map: " + String.join("; ", errors));
        maps.save(map);
        sessions.remove(admin.getUUID());
        owners.remove(draft.id(), admin.getUUID());
    }

    public synchronized boolean hasActiveSessions() { return !sessions.isEmpty(); }

    public synchronized void abandon(UUID administrator) {
        MapDraft draft = sessions.remove(administrator);
        if (draft != null) owners.remove(draft.id(), administrator);
    }

    private void refuseConcurrent(ServerPlayer admin, String id) {
        UUID owner = owners.get(id);
        if (owner != null && !owner.equals(admin.getUUID())) throw new IllegalStateException("Map is already being edited");
    }

    public synchronized void setWaitingSpawn(ServerPlayer admin, double radius) { draft(admin).setWaitingSpawn(fromPlayer(admin, radius)); }
    public synchronized void setDaySpawn(ServerPlayer admin, double radius) { draft(admin).setDaySpawn(fromPlayer(admin, radius)); }
    public synchronized void setDisplayName(ServerPlayer admin, String name) { draft(admin).setDisplayName(name); }
    public synchronized void setMapRadius(ServerPlayer admin, double radius) {
        MapDraft draft = draft(admin);
        CircularPlayArea area = draft.playArea();
        draft.setPlayArea(new CircularPlayArea(area == null ? admin.getX() : area.centerX(),
            area == null ? admin.getZ() : area.centerZ(), radius));
    }
    public synchronized void addHouse(ServerPlayer admin, double radius) { draft(admin).addPlayerSlot(); setHouse(admin, draft(admin).playerSlots().size() - 1, radius); }
    public synchronized void addMeetingSeat(ServerPlayer admin, double radius) {
        MapDraft draft = draft(admin);
        if (draft.playerSlots().isEmpty()) draft.addPlayerSlot();
        setMeetingSeat(admin, draft.playerSlots().size() - 1, radius);
    }
    public synchronized void addExecutionPosition(ServerPlayer admin, double radius) { draft(admin).addExecutionPosition(fromPlayer(admin, radius)); }
    public synchronized void clearHouses(ServerPlayer admin) {
        MapDraft draft = draft(admin);
        for (int index = draft.playerSlots().size() - 1; index >= 0; index--) draft.removePlayerSlot(index);
    }
    public synchronized void clearMeetingSeats(ServerPlayer admin) {
        MapDraft draft = draft(admin);
        for (int index = 0; index < draft.playerSlots().size(); index++) draft.setSlotMeetingSeat(index, null);
    }
    public synchronized void clearExecutionPositions(ServerPlayer admin) { draft(admin).clearExecutionPositions(); }
    public synchronized void setHouse(ServerPlayer admin, int index, double radius) {
        draft(admin).setSlotHouse(index, fromPlayer(admin, radius));
    }
    public synchronized void removeHouse(ServerPlayer admin, int index) { draft(admin).removePlayerSlot(index); }
    public synchronized void setMeetingSeat(ServerPlayer admin, int index, double radius) {
        draft(admin).setSlotMeetingSeat(index, fromPlayer(admin, radius));
    }
    public synchronized void removeMeetingSeat(ServerPlayer admin, int index) { draft(admin).setSlotMeetingSeat(index, null); }
    public synchronized void moveMeetingSeat(ServerPlayer admin, int from, int to) { draft(admin).moveSlot(from, to); }
    public synchronized void setExecutionPosition(ServerPlayer admin, int index, double radius) {
        draft(admin).setExecutionPosition(index, fromPlayer(admin, radius));
    }
    public synchronized void removeExecutionPosition(ServerPlayer admin, int index) { draft(admin).removeExecutionPosition(index); }

    private MapDraft draft(ServerPlayer admin) {
        MapDraft draft = editing(admin.getUUID());
        if (draft == null) throw new IllegalStateException("No map edit in progress");
        return draft;
    }

    private PositionRegion fromPlayer(ServerPlayer player, double radius) {
        return new PositionRegion(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(), radius);
    }
}

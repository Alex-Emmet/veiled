package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;

public final class MapEditorService {
    private final Map<UUID, MapDraft> sessions = new HashMap<>();
    private final Map<String, UUID> owners = new HashMap<>();
    private final MapManager maps;

    public MapEditorService(MapManager maps) {
        this.maps = maps;
    }

    public synchronized MapDraft editing(UUID administrator) { return sessions.get(administrator); }

    public synchronized MapDraft createMap(ServerPlayer admin, String id, double radius) {
        if (sessions.containsKey(admin.getUUID())) throw new IllegalStateException("You are already editing a map.");
        if (maps.get(id) != null) throw new IllegalArgumentException("Map already exists: " + id);
        refuseConcurrent(admin, id);
        MapDraft draft = new MapDraft(id, id, admin.level().dimension().identifier().toString(), radius);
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
        map = new MapDefinition(map.id(), map.displayName(), map.levelId(), map.waitingSpawn(), map.daySpawn(),
            map.candidateBlock(), map.houses(), map.meetingSeats(), map.executionPositions(), map.mapRadius(),
            draft.newMap() ? 1L : draft.baseRevision() + 1L);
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
    public synchronized void setCandidateBlock(ServerPlayer admin, double radius) { draft(admin).setCandidateBlock(fromPlayer(admin, radius)); }
    public synchronized void setDisplayName(ServerPlayer admin, String name) { draft(admin).setDisplayName(name); }
    public synchronized void setMapRadius(ServerPlayer admin, double radius) { draft(admin).setMapRadius(radius); }
    public synchronized void addHouse(ServerPlayer admin, double radius) { draft(admin).addHouse(fromPlayer(admin, radius)); }
    public synchronized void addMeetingSeat(ServerPlayer admin, double radius) { draft(admin).addMeetingSeat(fromPlayer(admin, radius)); }
    public synchronized void addExecutionPosition(ServerPlayer admin, double radius) { draft(admin).addExecutionPosition(fromPlayer(admin, radius)); }
    public synchronized void clearHouses(ServerPlayer admin) { draft(admin).clearHouses(); }
    public synchronized void clearMeetingSeats(ServerPlayer admin) { draft(admin).clearMeetingSeats(); }
    public synchronized void clearExecutionPositions(ServerPlayer admin) { draft(admin).clearExecutionPositions(); }
    public synchronized void setHouse(ServerPlayer admin, int index, double radius) {
        draft(admin).setHouse(index, fromPlayer(admin, radius));
    }
    public synchronized void removeHouse(ServerPlayer admin, int index) { draft(admin).removeHouse(index); }
    public synchronized void setMeetingSeat(ServerPlayer admin, int index, double radius) {
        draft(admin).setMeetingSeat(index, fromPlayer(admin, radius));
    }
    public synchronized void removeMeetingSeat(ServerPlayer admin, int index) { draft(admin).removeMeetingSeat(index); }
    public synchronized void moveMeetingSeat(ServerPlayer admin, int from, int to) { draft(admin).moveMeetingSeat(from, to); }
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
        return new PositionRegion(player.level().dimension().identifier().toString(), player.getX(), player.getY(),
            player.getZ(), player.getYRot(), player.getXRot(), radius);
    }
}

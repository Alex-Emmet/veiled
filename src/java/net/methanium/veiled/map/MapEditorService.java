package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;

public final class MapEditorService {
    private final Map<UUID, MapDraft> sessions = new HashMap<>();
    private final MapManager maps;

    public MapEditorService(MapManager maps) {
        this.maps = maps;
    }

    public MapDraft editing(UUID administrator) { return sessions.get(administrator); }

    public MapDraft createMap(ServerPlayer admin, String id, double radius) {
        if (maps.get(id) != null) throw new IllegalArgumentException("Map already exists: " + id);
        MapDraft draft = new MapDraft(id, id, admin.level().dimension().identifier().toString(), radius);
        sessions.put(admin.getUUID(), draft);
        return draft;
    }

    public MapDraft editMap(ServerPlayer admin, String id) {
        MapDefinition map = maps.get(id);
        if (map == null) throw new IllegalArgumentException("Unknown map: " + id);
        MapDraft draft = MapDraft.from(map);
        sessions.put(admin.getUUID(), draft);
        return draft;
    }

    public void cancel(ServerPlayer admin) { sessions.remove(admin.getUUID()); }

    public void save(ServerPlayer admin) {
        MapDraft draft = sessions.get(admin.getUUID());
        if (draft == null) throw new IllegalStateException("No map edit in progress");
        MapDefinition map = draft.build();
        List<String> errors = new MapValidator().validateDefinition(map);
        if (!errors.isEmpty()) throw new IllegalArgumentException(
            "Cannot save map: " + String.join("; ", errors));
        maps.save(map);
        sessions.remove(admin.getUUID());
    }

    public void setWaitingSpawn(ServerPlayer admin, double radius) { draft(admin).setWaitingSpawn(fromPlayer(admin, radius)); }
    public void setDaySpawn(ServerPlayer admin, double radius) { draft(admin).setDaySpawn(fromPlayer(admin, radius)); }
    public void setCandidateBlock(ServerPlayer admin, double radius) { draft(admin).setCandidateBlock(fromPlayer(admin, radius)); }
    public void setDisplayName(ServerPlayer admin, String name) { draft(admin).setDisplayName(name); }
    public void setMapRadius(ServerPlayer admin, double radius) { draft(admin).setMapRadius(radius); }
    public void addHouse(ServerPlayer admin, double radius) { draft(admin).addHouse(fromPlayer(admin, radius)); }
    public void addMeetingSeat(ServerPlayer admin, double radius) { draft(admin).addMeetingSeat(fromPlayer(admin, radius)); }
    public void addExecutionPosition(ServerPlayer admin, double radius) { draft(admin).addExecutionPosition(fromPlayer(admin, radius)); }
    public void clearHouses(ServerPlayer admin) { draft(admin).clearHouses(); }
    public void clearMeetingSeats(ServerPlayer admin) { draft(admin).clearMeetingSeats(); }
    public void clearExecutionPositions(ServerPlayer admin) { draft(admin).clearExecutionPositions(); }
    public void setHouse(ServerPlayer admin, int index, double radius) {
        draft(admin).setHouse(index, fromPlayer(admin, radius));
    }
    public void removeHouse(ServerPlayer admin, int index) { draft(admin).removeHouse(index); }
    public void setMeetingSeat(ServerPlayer admin, int index, double radius) {
        draft(admin).setMeetingSeat(index, fromPlayer(admin, radius));
    }
    public void removeMeetingSeat(ServerPlayer admin, int index) { draft(admin).removeMeetingSeat(index); }
    public void setExecutionPosition(ServerPlayer admin, int index, double radius) {
        draft(admin).setExecutionPosition(index, fromPlayer(admin, radius));
    }
    public void removeExecutionPosition(ServerPlayer admin, int index) { draft(admin).removeExecutionPosition(index); }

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

package net.methanium.veiled.map;

import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import net.methanium.veiled.server.GameRuleException;
import net.minecraft.server.level.ServerPlayer;

public final class MapAdministrationService {
    private final MapManager maps;
    private final BooleanSupplier waiting;

    public MapAdministrationService(MapManager maps, BooleanSupplier waiting) {
        this.maps = maps;
        this.waiting = waiting;
    }

    private void requireWaiting() {
        if (!waiting.getAsBoolean()) throw new GameRuleException("MAP_EDITING_REQUIRES_WAITING");
    }

    private MapEditorService editor() {
        requireWaiting();
        return maps.editorInternal();
    }

    public MapDraft create(ServerPlayer admin, String id, double radius) { return editor().createMap(admin, id, radius); }
    public MapDraft edit(ServerPlayer admin, String id) { return editor().editMap(admin, id); }
    public void save(ServerPlayer admin) { editor().save(admin); }
    public void cancel(ServerPlayer admin) { editor().cancel(admin); }
    public void setWaitingSpawn(ServerPlayer admin, double radius) { editor().setWaitingSpawn(admin, radius); }
    public void setDaySpawn(ServerPlayer admin, double radius) { editor().setDaySpawn(admin, radius); }
    public void setCandidateBlock(ServerPlayer admin, double radius) { editor().setCandidateBlock(admin, radius); }
    public void setDisplayName(ServerPlayer admin, String name) { editor().setDisplayName(admin, name); }
    public void setMapRadius(ServerPlayer admin, double radius) { editor().setMapRadius(admin, radius); }
    public void addHouse(ServerPlayer admin, double radius) { editor().addHouse(admin, radius); }
    public void clearHouses(ServerPlayer admin) { editor().clearHouses(admin); }
    public void setHouse(ServerPlayer admin, int index, double radius) { editor().setHouse(admin, index, radius); }
    public void removeHouse(ServerPlayer admin, int index) { editor().removeHouse(admin, index); }
    public void addMeetingSeat(ServerPlayer admin, double radius) { editor().addMeetingSeat(admin, radius); }
    public void clearMeetingSeats(ServerPlayer admin) { editor().clearMeetingSeats(admin); }
    public void setMeetingSeat(ServerPlayer admin, int index, double radius) { editor().setMeetingSeat(admin, index, radius); }
    public void removeMeetingSeat(ServerPlayer admin, int index) { editor().removeMeetingSeat(admin, index); }
    public void moveMeetingSeat(ServerPlayer admin, int from, int to) { editor().moveMeetingSeat(admin, from, to); }
    public void addExecutionPosition(ServerPlayer admin, double radius) { editor().addExecutionPosition(admin, radius); }
    public void clearExecutionPositions(ServerPlayer admin) { editor().clearExecutionPositions(admin); }
    public void setExecutionPosition(ServerPlayer admin, int index, double radius) { editor().setExecutionPosition(admin, index, radius); }
    public void removeExecutionPosition(ServerPlayer admin, int index) { editor().removeExecutionPosition(admin, index); }

    public MapDraft draft(UUID administrator) {
        requireWaiting();
        return maps.editorInternal().editing(administrator);
    }

    public List<String> validateDraft(ServerPlayer admin) {
        MapDraft draft = editor().editing(admin.getUUID());
        if (draft == null) throw new IllegalStateException("No active map draft");
        return new MapValidator().validateDefinition(draft.build());
    }

    public void abandon(UUID administrator) {
        requireWaiting();
        editor().abandon(administrator);
    }

    public boolean hasActiveSessions() {
        return maps.editorInternal().hasActiveSessions();
    }
}

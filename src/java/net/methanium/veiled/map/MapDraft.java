package net.methanium.veiled.map;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigs;

public final class MapDraft {
    private final String id;
    private String displayName;
    private String worldTemplateId;
    private CircularPlayArea playArea;
    private GameConfig gameDefaults;
    private PositionRegion daySpawn;
    private PositionRegion meetingArea;
    private final List<PlayerSlot> playerSlots = new ArrayList<>();
    private final List<PositionRegion> executionPositions = new ArrayList<>();
    private final long baseRevision;
    private final boolean newMap;

    public MapDraft(String id, String displayName, String worldTemplateId, CircularPlayArea playArea) {
        this(id, displayName, worldTemplateId, playArea, GameConfigs.standard(), 0L, true);
    }

    public MapDraft(String id, String displayName, String worldTemplateId, CircularPlayArea playArea,
            PositionRegion daySpawn) {
        this(id, displayName, worldTemplateId, playArea, GameConfigs.standard(), 0L, true);
        this.daySpawn = daySpawn;
    }

    private MapDraft(String id, String displayName, String worldTemplateId, CircularPlayArea playArea,
            GameConfig gameDefaults, long baseRevision, boolean newMap) {
        this.id = id;
        this.displayName = displayName;
        this.worldTemplateId = worldTemplateId;
        this.playArea = playArea;
        this.gameDefaults = gameDefaults;
        this.baseRevision = baseRevision;
        this.newMap = newMap;
    }

    public static MapDraft from(MapDefinition map) {
        MapDraft draft = new MapDraft(map.id(), map.displayName(), map.worldTemplateId(), map.playArea(),
            map.gameDefaults(), map.revision(), false);
        draft.daySpawn = map.daySpawn();
        draft.meetingArea = map.meetingArea();
        draft.playerSlots.addAll(map.playerSlots());
        draft.executionPositions.addAll(map.executionPositions());
        return draft;
    }

    public static MapDraft fork(String newId, MapDefinition source) {
        MapDraft draft = new MapDraft(newId, source.displayName(), newId, source.playArea(), source.gameDefaults(), 0L, true);
        draft.daySpawn = source.daySpawn();
        draft.meetingArea = source.meetingArea();
        draft.playerSlots.addAll(source.playerSlots());
        draft.executionPositions.addAll(source.executionPositions());
        return draft;
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public String worldTemplateId() { return worldTemplateId; }
    public CircularPlayArea playArea() { return playArea; }
    public GameConfig gameDefaults() { return gameDefaults; }
    public void setGameDefaults(GameConfig value) { gameDefaults = value; }
    public PositionRegion daySpawn() { return daySpawn; }
    public PositionRegion meetingArea() { return meetingArea; }
    public List<PlayerSlot> playerSlots() { return List.copyOf(playerSlots); }
    public List<PositionRegion> executionPositions() { return List.copyOf(executionPositions); }
    public MapDraftState snapshot() {
        return new MapDraftState(displayName, playArea, daySpawn, playerSlots, executionPositions, gameDefaults, meetingArea);
    }
    public void restore(MapDraftState state) {
        displayName = state.displayName();
        playArea = state.playArea();
        daySpawn = state.daySpawn();
        meetingArea = state.meetingArea();
        gameDefaults = state.gameDefaults();
        playerSlots.clear();
        playerSlots.addAll(state.playerSlots());
        executionPositions.clear();
        executionPositions.addAll(state.executionPositions());
    }
    public void setDisplayName(String value) { displayName = value; }
    public void setWorldTemplateId(String value) { worldTemplateId = value; }
    public void setPlayArea(CircularPlayArea value) { playArea = value; }
    public void setDaySpawn(PositionRegion value) { daySpawn = value; }
    public void setMeetingArea(PositionRegion value) { meetingArea = value; }
    public void addPlayerSlot() { playerSlots.add(new PlayerSlot(null, null)); }
    public void insertPlayerSlot(int index) {
        if (index < 0 || index > playerSlots.size()) throw new IllegalArgumentException("Slot index out of range: " + index);
        playerSlots.add(index, new PlayerSlot(null, null));
    }
    public void swapPlayerSlots(int first, int second) {
        java.util.Collections.swap(playerSlots, requireIndex(playerSlots, first), requireIndex(playerSlots, second));
    }
    public void removePlayerSlot(int index) { playerSlots.remove(requireIndex(playerSlots, index)); }
    public void setSlotHouse(int index, PositionRegion value) {
        PlayerSlot old = playerSlots.get(requireIndex(playerSlots, index));
        playerSlots.set(index, new PlayerSlot(value, old.meetingSeat()));
    }
    public void setSlotMeetingSeat(int index, PositionRegion value) {
        PlayerSlot old = playerSlots.get(requireIndex(playerSlots, index));
        playerSlots.set(index, new PlayerSlot(old.house(), value));
    }
    public void moveSlot(int from, int to) {
        requireIndex(playerSlots, from);
        if (to < 0 || to >= playerSlots.size()) throw new IllegalArgumentException("Slot index out of range: " + to);
        PlayerSlot value = playerSlots.remove(from);
        playerSlots.add(to, value);
    }
    public void addExecutionPosition(PositionRegion value) { executionPositions.add(value); }
    public void setExecutionPosition(int index, PositionRegion value) {
        executionPositions.set(requireIndex(executionPositions, index), value);
    }
    public void removeExecutionPosition(int index) { executionPositions.remove(requireIndex(executionPositions, index)); }
    public void clearExecutionPositions() { executionPositions.clear(); }

    private static int requireIndex(List<?> values, int index) {
        if (index < 0 || index >= values.size()) throw new IllegalArgumentException("Position index out of range: " + index);
        return index;
    }

    public MapDefinition build(long revision) {
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, displayName, worldTemplateId, playArea,
            daySpawn, playerSlots, executionPositions, gameDefaults, revision, meetingArea);
    }

    public MapDefinition build() { return build(newMap ? 0L : baseRevision); }
    public long baseRevision() { return baseRevision; }
    public boolean newMap() { return newMap; }
}

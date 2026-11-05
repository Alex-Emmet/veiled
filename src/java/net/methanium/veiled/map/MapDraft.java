package net.methanium.veiled.map;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigs;
import net.methanium.veiled.map.cartography.CartographyDefinition;

public final class MapDraft {
    private final String id;
    private String displayName;
    private String worldTemplateId;
    private PlayArea playArea;
    private VerticalPlayBounds verticalBounds = new VerticalPlayBounds(-10, 10);
    private GameConfig gameDefaults;
    private PositionRegion daySpawn;
    private PositionRegion meetingArea;
    private CartographyDefinition cartography;
    private final List<PlayerSlot> playerSlots = new ArrayList<>();
    private final List<PositionRegion> executionPositions = new ArrayList<>();

    public MapDraft(String id, String displayName, String worldTemplateId, PlayArea playArea) {
        this(id, displayName, worldTemplateId, playArea, GameConfigs.standard());
    }

    public MapDraft(String id, String displayName, String worldTemplateId, PlayArea playArea,
            PositionRegion daySpawn) {
        this(id, displayName, worldTemplateId, playArea, GameConfigs.standard());
        this.daySpawn = daySpawn;
        verticalBounds = VerticalPlayBounds.aroundPositions(daySpawn, null, List.of(), List.of());
    }

    private MapDraft(String id, String displayName, String worldTemplateId, PlayArea playArea,
            GameConfig gameDefaults) {
        this.id = id;
        this.displayName = displayName;
        this.worldTemplateId = worldTemplateId;
        this.playArea = playArea;
        this.gameDefaults = gameDefaults;
    }

    public static MapDraft from(MapDefinition map) {
        MapDraft draft = new MapDraft(map.id(), map.displayName(), map.worldTemplateId(), map.playArea(), map.gameDefaults());
        draft.daySpawn = map.daySpawn();
        draft.verticalBounds = map.verticalBounds();
        draft.meetingArea = map.meetingArea();
        draft.cartography = map.cartography();
        draft.playerSlots.addAll(map.playerSlots());
        draft.executionPositions.addAll(map.executionPositions());
        return draft;
    }

    public static MapDraft fork(String newId, MapDefinition source) {
        MapDraft draft = new MapDraft(newId, source.displayName(), newId, source.playArea(), source.gameDefaults());
        draft.daySpawn = source.daySpawn();
        draft.verticalBounds = source.verticalBounds();
        draft.meetingArea = source.meetingArea();
        draft.cartography = source.cartography();
        draft.playerSlots.addAll(source.playerSlots());
        draft.executionPositions.addAll(source.executionPositions());
        return draft;
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public String worldTemplateId() { return worldTemplateId; }
    public PlayArea playArea() { return playArea; }
    public VerticalPlayBounds verticalBounds() { return verticalBounds; }
    public void setVerticalBounds(VerticalPlayBounds value) { verticalBounds = java.util.Objects.requireNonNull(value); }
    public void expandVerticalBoundsFor(PositionRegion region) {
        if (region != null) verticalBounds = verticalBounds.expandedTo(region.y());
    }
    public GameConfig gameDefaults() { return gameDefaults; }
    public void setGameDefaults(GameConfig value) { gameDefaults = value; }
    public PositionRegion daySpawn() { return daySpawn; }
    public PositionRegion meetingArea() { return meetingArea; }
    public CartographyDefinition cartography() { return cartography; }
    public void setCartography(CartographyDefinition value) { cartography = value; }
    public List<PlayerSlot> playerSlots() { return List.copyOf(playerSlots); }
    public List<PositionRegion> executionPositions() { return List.copyOf(executionPositions); }
    public MapDraftState snapshot() {
        return new MapDraftState(displayName, playArea, verticalBounds, daySpawn, playerSlots, executionPositions, gameDefaults, meetingArea, cartography);
    }

    public MapDraft isolatedCopy() {
        MapDraft copy = new MapDraft(
            id,
            displayName,
            worldTemplateId,
            playArea,
            gameDefaults
        );
        copy.restore(snapshot());
        return copy;
    }

    public void restore(MapDraftState state) {
        displayName = state.displayName();
        playArea = state.playArea();
        verticalBounds = state.verticalBounds();
        daySpawn = state.daySpawn();
        meetingArea = state.meetingArea();
        cartography = state.cartography();
        gameDefaults = state.gameDefaults();
        playerSlots.clear();
        playerSlots.addAll(state.playerSlots());
        executionPositions.clear();
        executionPositions.addAll(state.executionPositions());
    }
    public void setDisplayName(String value) { displayName = value; }
    public void setPlayArea(PlayArea value) { playArea = value; }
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
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, displayName, worldTemplateId, playArea, verticalBounds,
            daySpawn, playerSlots, executionPositions, gameDefaults, revision, meetingArea, cartography);
    }

    public MapDefinition build() { return build(0L); }
}

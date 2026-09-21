package net.methanium.veiled.map;

import java.util.ArrayList;
import java.util.List;

public final class MapDraft {
    private final String id;
    private String displayName;
    private String levelId;
    private PositionRegion waitingSpawn;
    private PositionRegion daySpawn;
    private PositionRegion candidateBlock;
    private final List<PositionRegion> houses = new ArrayList<>();
    private final List<PositionRegion> meetingSeats = new ArrayList<>();
    private final List<PositionRegion> executionPositions = new ArrayList<>();
    private double mapRadius;
    private final long baseRevision;
    private final boolean newMap;

    public MapDraft(String id, String displayName, String levelId, double mapRadius) {
        this(id, displayName, levelId, mapRadius, 0L, true);
    }

    private MapDraft(String id, String displayName, String levelId, double mapRadius, long baseRevision, boolean newMap) {
        this.id = id;
        this.displayName = displayName;
        this.levelId = levelId;
        this.mapRadius = mapRadius;
        this.baseRevision = baseRevision;
        this.newMap = newMap;
    }

    public static MapDraft from(MapDefinition map) {
        MapDraft draft = new MapDraft(map.id(), map.displayName(), map.levelId(), map.mapRadius(), map.revision(), false);
        draft.waitingSpawn = map.waitingSpawn();
        draft.daySpawn = map.daySpawn();
        draft.candidateBlock = map.candidateBlock();
        if (map.houses() != null) draft.houses.addAll(map.houses());
        if (map.meetingSeats() != null) draft.meetingSeats.addAll(map.meetingSeats());
        if (map.executionPositions() != null) draft.executionPositions.addAll(map.executionPositions());
        return draft;
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public String levelId() { return levelId; }
    public double mapRadius() { return mapRadius; }
    public void setDisplayName(String value) { displayName = value; }
    public void setLevelId(String value) { levelId = value; }
    public void setMapRadius(double value) { mapRadius = value; }
    public PositionRegion waitingSpawn() { return waitingSpawn; }
    public PositionRegion daySpawn() { return daySpawn; }
    public PositionRegion candidateBlock() { return candidateBlock; }
    public List<PositionRegion> houses() { return List.copyOf(houses); }
    public List<PositionRegion> meetingSeats() { return List.copyOf(meetingSeats); }
    public List<PositionRegion> executionPositions() { return List.copyOf(executionPositions); }
    public void setWaitingSpawn(PositionRegion value) { waitingSpawn = value; }
    public void setDaySpawn(PositionRegion value) { daySpawn = value; }
    public void setCandidateBlock(PositionRegion value) { candidateBlock = value; }
    public void addHouse(PositionRegion value) { houses.add(value); }
    public void addMeetingSeat(PositionRegion value) { meetingSeats.add(value); }
    public void addExecutionPosition(PositionRegion value) { executionPositions.add(value); }
    public void clearHouses() { houses.clear(); }
    public void clearMeetingSeats() { meetingSeats.clear(); }
    public void clearExecutionPositions() { executionPositions.clear(); }
    public void setHouse(int index, PositionRegion value) { houses.set(requireIndex(houses, index), value); }
    public void removeHouse(int index) { houses.remove(requireIndex(houses, index)); }
    public void setMeetingSeat(int index, PositionRegion value) { meetingSeats.set(requireIndex(meetingSeats, index), value); }
    public void removeMeetingSeat(int index) { meetingSeats.remove(requireIndex(meetingSeats, index)); }
    public void moveMeetingSeat(int from, int to) {
        PositionRegion value = meetingSeats.remove(requireIndex(meetingSeats, from));
        if (to < 0 || to > meetingSeats.size()) throw new IllegalArgumentException("Seat index out of range: " + to);
        meetingSeats.add(to, value);
    }
    public void setExecutionPosition(int index, PositionRegion value) {
        executionPositions.set(requireIndex(executionPositions, index), value);
    }
    public void removeExecutionPosition(int index) {
        executionPositions.remove(requireIndex(executionPositions, index));
    }

    private static int requireIndex(List<?> values, int index) {
        if (index < 0 || index >= values.size()) throw new IllegalArgumentException(
            "Position index out of range: " + index);
        return index;
    }

    public MapDefinition build() {
        return new MapDefinition(id, displayName, levelId, waitingSpawn, daySpawn, candidateBlock,
            List.copyOf(houses), List.copyOf(meetingSeats), List.copyOf(executionPositions), mapRadius);
    }

    public long baseRevision() { return baseRevision; }
    public boolean newMap() { return newMap; }
}

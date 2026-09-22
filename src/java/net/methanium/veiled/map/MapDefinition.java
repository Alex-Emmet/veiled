package net.methanium.veiled.map;

import java.util.List;

public record MapDefinition(
    String id,
    String displayName,

    String levelId,

    PositionRegion waitingSpawn,
    PositionRegion daySpawn,

    List<PositionRegion> houses,
    List<PositionRegion> meetingSeats,
    List<PositionRegion> executionPositions,

    double mapRadius,
    long revision
) {
    public MapDefinition {
        houses = List.copyOf(houses == null ? List.of() : houses);
        meetingSeats = List.copyOf(meetingSeats == null ? List.of() : meetingSeats);
        executionPositions = List.copyOf(executionPositions == null ? List.of() : executionPositions);
    }

    public MapDefinition(String id, String displayName, String levelId, PositionRegion waitingSpawn,
            PositionRegion daySpawn, List<PositionRegion> houses, List<PositionRegion> meetingSeats,
            List<PositionRegion> executionPositions, double mapRadius) {
        this(id, displayName, levelId, waitingSpawn, daySpawn, houses, meetingSeats, executionPositions,
            mapRadius, 0L);
    }

    public MapDefinition(String id, String displayName, String levelId, PositionRegion waitingSpawn,
            PositionRegion daySpawn, PositionRegion ignoredCandidateBlock, List<PositionRegion> houses,
            List<PositionRegion> meetingSeats, List<PositionRegion> executionPositions, double mapRadius) {
        this(id, displayName, levelId, waitingSpawn, daySpawn, houses, meetingSeats,
            executionPositions, mapRadius, 0L);
    }
}

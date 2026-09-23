package net.methanium.veiled.map;

import java.util.List;

public record MapDefinition(
    int schemaVersion,
    String id,
    String displayName,
    String worldTemplateId,
    CircularPlayArea playArea,
    PositionRegion waitingSpawn,
    PositionRegion daySpawn,
    List<PlayerSlot> playerSlots,
    List<PositionRegion> executionPositions,
    long revision
) {
    public static final int CURRENT_SCHEMA = 1;

    public MapDefinition {
        playerSlots = List.copyOf(playerSlots == null ? List.of() : playerSlots);
        executionPositions = List.copyOf(executionPositions == null ? List.of() : executionPositions);
    }

    public int capacity() {
        return playerSlots.size();
    }
}

package net.methanium.veiled.map;

import java.util.List;

public record MapDraftState(
    String displayName,
    CircularPlayArea playArea,
    PositionRegion waitingSpawn,
    PositionRegion daySpawn,
    List<PlayerSlot> playerSlots,
    List<PositionRegion> executionPositions
) {
    public MapDraftState {
        playerSlots = List.copyOf(playerSlots);
        executionPositions = List.copyOf(executionPositions);
    }
}

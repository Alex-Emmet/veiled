package net.methanium.veiled.map;

import java.util.List;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.map.cartography.CartographyDefinition;

public record MapDraftState(
    String displayName,
    CircularPlayArea playArea,
    VerticalPlayBounds verticalBounds,
    PositionRegion daySpawn,
    List<PlayerSlot> playerSlots,
    List<PositionRegion> executionPositions,
    GameConfig gameDefaults,
    PositionRegion meetingArea,
    CartographyDefinition cartography
) {
    public MapDraftState {
        playerSlots = List.copyOf(playerSlots);
        executionPositions = List.copyOf(executionPositions);
    }
}

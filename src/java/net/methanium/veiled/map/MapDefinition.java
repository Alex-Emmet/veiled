package net.methanium.veiled.map;

import java.util.List;
import net.methanium.veiled.config.GameConfig;

public record MapDefinition(
    int schemaVersion,
    String id,
    String displayName,
    String worldTemplateId,
    CircularPlayArea playArea,
    PositionRegion daySpawn,
    List<PlayerSlot> playerSlots,
    List<PositionRegion> executionPositions,
    GameConfig gameDefaults,
    long revision
) {
    public static final int CURRENT_SCHEMA = 4;

    public MapDefinition {
        playerSlots = List.copyOf(playerSlots == null ? List.of() : playerSlots);
        executionPositions = List.copyOf(executionPositions == null ? List.of() : executionPositions);
    }

    public int capacity() {
        return playerSlots.size();
    }
}

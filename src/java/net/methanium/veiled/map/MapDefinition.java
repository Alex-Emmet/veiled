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
    public static final int CURRENT_SCHEMA = 3;

    public MapDefinition {
        playerSlots = List.copyOf(playerSlots == null ? List.of() : playerSlots);
        executionPositions = List.copyOf(executionPositions == null ? List.of() : executionPositions);
    }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            CircularPlayArea playArea, PositionRegion daySpawn, List<PlayerSlot> playerSlots,
            List<PositionRegion> executionPositions, long revision) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, daySpawn, playerSlots,
            executionPositions, net.methanium.veiled.config.GameConfigs.standard(), revision);
    }

    public int capacity() {
        return playerSlots.size();
    }
}

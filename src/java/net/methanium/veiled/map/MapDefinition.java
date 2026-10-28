package net.methanium.veiled.map;

import java.util.List;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.map.cartography.CartographyDefinition;

public record MapDefinition(
    int schemaVersion,
    String id,
    String displayName,
    String worldTemplateId,
    CircularPlayArea playArea,
    VerticalPlayBounds verticalBounds,
    PositionRegion daySpawn,
    List<PlayerSlot> playerSlots,
    List<PositionRegion> executionPositions,
    GameConfig gameDefaults,
    long revision,
    PositionRegion meetingArea,
    CartographyDefinition cartography
) {
    public static final int CURRENT_SCHEMA = 6;

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            CircularPlayArea playArea, VerticalPlayBounds verticalBounds, PositionRegion daySpawn,
            List<PlayerSlot> playerSlots, List<PositionRegion> executionPositions, GameConfig gameDefaults,
            long revision, PositionRegion meetingArea) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, verticalBounds, daySpawn,
            playerSlots, executionPositions, gameDefaults, revision, meetingArea, null);
    }

    public boolean hasCartography() { return cartography != null; }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            CircularPlayArea playArea, PositionRegion daySpawn, List<PlayerSlot> playerSlots,
            List<PositionRegion> executionPositions, GameConfig gameDefaults, long revision, PositionRegion meetingArea) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea,
            VerticalPlayBounds.aroundPositions(daySpawn, meetingArea, playerSlots, executionPositions),
            daySpawn, playerSlots, executionPositions, gameDefaults, revision, meetingArea);
    }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            CircularPlayArea playArea, PositionRegion daySpawn, List<PlayerSlot> playerSlots,
            List<PositionRegion> executionPositions, GameConfig gameDefaults, long revision) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, daySpawn, playerSlots,
            executionPositions, gameDefaults, revision, null);
    }

    public MapDefinition {
        playerSlots = List.copyOf(playerSlots == null ? List.of() : playerSlots);
        executionPositions = List.copyOf(executionPositions == null ? List.of() : executionPositions);
    }

    public int capacity() {
        return playerSlots.size();
    }
}

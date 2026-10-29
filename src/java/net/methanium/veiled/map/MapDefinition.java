package net.methanium.veiled.map;

import java.util.List;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.map.cartography.CartographyDefinition;

public record MapDefinition(
    int schemaVersion,
    String id,
    String displayName,
    String worldTemplateId,
    PlayArea playArea,
    VerticalPlayBounds verticalBounds,
    PositionRegion daySpawn,
    List<PlayerSlot> playerSlots,
    List<PositionRegion> executionPositions,
    GameConfig gameDefaults,
    long revision,
    PositionRegion meetingArea,
    CartographyDefinition cartography,
    long artifactRevision
) {
    public static final int CURRENT_SCHEMA = 8;

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, VerticalPlayBounds verticalBounds, PositionRegion daySpawn,
            List<PlayerSlot> playerSlots, List<PositionRegion> executionPositions, GameConfig gameDefaults,
            long revision, PositionRegion meetingArea, CartographyDefinition cartography) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, verticalBounds, daySpawn,
            playerSlots, executionPositions, gameDefaults, revision, meetingArea, cartography, revision);
    }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, VerticalPlayBounds verticalBounds, PositionRegion daySpawn,
            List<PlayerSlot> playerSlots, List<PositionRegion> executionPositions, GameConfig gameDefaults,
            long revision, PositionRegion meetingArea) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, verticalBounds, daySpawn,
            playerSlots, executionPositions, gameDefaults, revision, meetingArea, null);
    }

    public boolean hasCartography() { return cartography != null; }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, PositionRegion daySpawn, List<PlayerSlot> playerSlots,
            List<PositionRegion> executionPositions, GameConfig gameDefaults, long revision, PositionRegion meetingArea) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea,
            VerticalPlayBounds.aroundPositions(daySpawn, meetingArea, playerSlots, executionPositions),
            daySpawn, playerSlots, executionPositions, gameDefaults, revision, meetingArea);
    }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, PositionRegion daySpawn, List<PlayerSlot> playerSlots,
            List<PositionRegion> executionPositions, GameConfig gameDefaults, long revision) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, daySpawn, playerSlots,
            executionPositions, gameDefaults, revision, null);
    }

    public MapDefinition {
        // Older documents used the metadata revision for every artifact.
        if (artifactRevision == 0) artifactRevision = revision;
        if (artifactRevision < 0 || artifactRevision > revision) throw new IllegalArgumentException("Invalid map artifact revision");
        playerSlots = List.copyOf(playerSlots == null ? List.of() : playerSlots);
        executionPositions = List.copyOf(executionPositions == null ? List.of() : executionPositions);
    }

    public MapDefinition withArtifactRevision(long value) {
        return new MapDefinition(schemaVersion, id, displayName, worldTemplateId, playArea, verticalBounds,
            daySpawn, playerSlots, executionPositions, gameDefaults, revision, meetingArea, cartography, value);
    }

    public boolean sameGeometryAs(MapDefinition other) {
        return other != null && java.util.Objects.equals(id, other.id)
            && java.util.Objects.equals(worldTemplateId, other.worldTemplateId)
            && java.util.Objects.equals(playArea, other.playArea)
            && java.util.Objects.equals(verticalBounds, other.verticalBounds)
            && java.util.Objects.equals(daySpawn, other.daySpawn)
            && playerSlots.equals(other.playerSlots) && executionPositions.equals(other.executionPositions)
            && java.util.Objects.equals(meetingArea, other.meetingArea);
    }

    public int capacity() {
        return playerSlots.size();
    }
}

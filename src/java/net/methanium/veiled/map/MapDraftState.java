package net.methanium.veiled.map;

import java.util.List;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.map.cartography.CartographyDefinition;

public record MapDraftState(
    String displayName,
    PlayArea playArea,
    VerticalPlayBounds verticalBounds,
    PositionRegion daySpawn,
    List<PlayerSlot> playerSlots,
    List<PositionRegion> executionPositions,
    GameConfig gameDefaults,
    PositionRegion meetingArea,
    CartographyDefinition cartography,
    MapKind kind,
    net.methanium.veiled.map.spatial.SpatialMetadata spatial,
    net.methanium.veiled.hosting.catalogue.MapPanoramaRef panorama
) {
    public MapDraftState(String displayName, PlayArea playArea, VerticalPlayBounds verticalBounds,
            PositionRegion daySpawn, List<PlayerSlot> playerSlots, List<PositionRegion> executionPositions,
            GameConfig gameDefaults, PositionRegion meetingArea, CartographyDefinition cartography, MapKind kind,
            net.methanium.veiled.map.spatial.SpatialMetadata spatial) {
        this(displayName, playArea, verticalBounds, daySpawn, playerSlots, executionPositions, gameDefaults,
            meetingArea, cartography, kind, spatial, null);
    }
    public MapDraftState(String displayName, PlayArea playArea, VerticalPlayBounds verticalBounds,
            PositionRegion daySpawn, List<PlayerSlot> playerSlots, List<PositionRegion> executionPositions,
            GameConfig gameDefaults, PositionRegion meetingArea, CartographyDefinition cartography) {
        this(displayName, playArea, verticalBounds, daySpawn, playerSlots, executionPositions, gameDefaults,
            meetingArea, cartography, MapKind.MATCH, net.methanium.veiled.map.spatial.SpatialMetadata.EMPTY);
    }

    public MapDraftState {
        java.util.Objects.requireNonNull(kind);
        java.util.Objects.requireNonNull(spatial);
        playerSlots = List.copyOf(playerSlots);
        executionPositions = List.copyOf(executionPositions);
    }
}

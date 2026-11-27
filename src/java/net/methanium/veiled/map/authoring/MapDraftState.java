package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;

import java.util.List;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;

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
    net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef panorama,
    PathNetworkDefinition paths,
    Integer boundaryCompilerVersion
) {
    public MapDraftState(String displayName, PlayArea playArea, VerticalPlayBounds verticalBounds,
            PositionRegion daySpawn, List<PlayerSlot> playerSlots, List<PositionRegion> executionPositions,
            GameConfig gameDefaults, PositionRegion meetingArea, CartographyDefinition cartography, MapKind kind,
            net.methanium.veiled.map.spatial.SpatialMetadata spatial) {
        this(displayName, playArea, verticalBounds, daySpawn, playerSlots, executionPositions, gameDefaults,
            meetingArea, cartography, kind, spatial, null, PathNetworkDefinition.EMPTY, null);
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
        java.util.Objects.requireNonNull(paths);
        playerSlots = List.copyOf(playerSlots);
        executionPositions = List.copyOf(executionPositions);
    }

    MapDraftState withCartography(CartographyDefinition replacement) {
        return new MapDraftState(displayName, playArea, verticalBounds, daySpawn, playerSlots, executionPositions,
            gameDefaults, meetingArea, replacement, kind, spatial, panorama, paths, boundaryCompilerVersion);
    }
}

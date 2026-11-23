package net.methanium.veiled.server.lobby.codec;

import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;

import java.util.List;
import java.util.Objects;

public record LobbyDefinitionV1(int schema, String id, String displayName, String worldTemplateId,
        PlayArea playArea, VerticalPlayBounds verticalBounds, PositionRegion spawn, long metadataRevision,
        long artifactRevision, SpatialMetadata spatial, CartographyDefinition cartography, MapPanoramaRef panorama) {
    public static final int SCHEMA = 1;

    public LobbyDefinitionV1 {
        if (schema != SCHEMA || !MapIds.valid(id) || displayName == null || displayName.isBlank()
                || worldTemplateId == null || !worldTemplateId.matches("[a-z0-9_-]+")
                || artifactRevision <= 0 || artifactRevision > metadataRevision) {
            throw new IllegalArgumentException("Invalid lobby descriptor");
        }
        Objects.requireNonNull(playArea);
        Objects.requireNonNull(verticalBounds);
        Objects.requireNonNull(spawn);
        Objects.requireNonNull(spatial);
    }

    public static LobbyDefinitionV1 fromMap(MapDefinition map) {
        if (map.kind() != MapKind.LOBBY) throw new IllegalArgumentException("Lobby map required");
        return new LobbyDefinitionV1(SCHEMA, map.id(), map.displayName(), map.worldTemplateId(), map.playArea(),
            map.verticalBounds(), map.daySpawn(), map.revision(), map.artifactRevision(), map.spatial(),
            map.cartography(), map.panorama());
    }

    public MapDefinition runtimeProjection() {
        return runtimeProjection(PathNetworkDefinition.EMPTY);
    }

    MapDefinition runtimeProjection(PathNetworkDefinition paths) {
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, displayName, worldTemplateId, playArea,
            verticalBounds, spawn, List.of(), List.of(), GameConfigs.standard(), metadataRevision, null,
            cartography, artifactRevision, MapKind.LOBBY, spatial, panorama, paths);
    }
}

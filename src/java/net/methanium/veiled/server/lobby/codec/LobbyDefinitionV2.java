package net.methanium.veiled.server.lobby.codec;

import java.util.Objects;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;

record LobbyDefinitionV2(int schema, LobbyDefinitionV1 geometry, PathNetworkDefinition paths) {
    private static final int SCHEMA = 2;

    LobbyDefinitionV2 {
        if (schema != SCHEMA) throw new IllegalArgumentException("Invalid lobby descriptor schema");
        Objects.requireNonNull(geometry);
        Objects.requireNonNull(paths);
    }

    static LobbyDefinitionV2 fromMap(MapDefinition map) {
        return new LobbyDefinitionV2(SCHEMA, LobbyDefinitionV1.fromMap(map), map.paths());
    }

    MapDefinition runtimeProjection() {
        return geometry.runtimeProjection(paths);
    }
}

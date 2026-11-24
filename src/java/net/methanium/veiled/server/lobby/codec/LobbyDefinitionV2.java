package net.methanium.veiled.server.lobby.codec;

import java.util.Objects;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.PathSourceV1;

record LobbyDefinitionV2(int schema, LobbyDefinitionV1 geometry, PathSourceV1 paths) {
    private static final int SCHEMA = 2;

    LobbyDefinitionV2 {
        if (schema != SCHEMA) throw new IllegalArgumentException("Invalid lobby descriptor schema");
        Objects.requireNonNull(geometry);
        Objects.requireNonNull(paths);
    }

    MapDefinition runtimeProjection() {
        return geometry.runtimeProjection(paths.runtimeProjection());
    }
}

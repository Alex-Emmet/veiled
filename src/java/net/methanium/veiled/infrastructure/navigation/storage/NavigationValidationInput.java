package net.methanium.veiled.infrastructure.navigation.storage;

import java.util.List;
import java.util.Objects;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathDefinitionDigest;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.spatial.SpatialDestinations;

public record NavigationValidationInput(List<PositionRegion> destinations, PathNetworkDefinition paths) {
    public NavigationValidationInput {
        destinations = destinations.stream().filter(Objects::nonNull).toList();
        Objects.requireNonNull(paths);
    }

    public static NavigationValidationInput from(MapDefinition map) {
        return new NavigationValidationInput(SpatialDestinations.required(map), map.paths());
    }

    public String pathDigest() { return PathDefinitionDigest.of(paths); }
    public boolean hasPaths() { return !paths.points().isEmpty(); }
}

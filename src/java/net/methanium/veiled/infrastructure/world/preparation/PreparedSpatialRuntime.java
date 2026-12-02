package net.methanium.veiled.infrastructure.world.preparation;

import java.util.Objects;
import java.util.function.Supplier;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;

public record PreparedSpatialRuntime(RuntimeMap world, AcousticRuntime acoustics,
        NavigationTransferData navigation, SpatialMetadata spatial, Cartography cartography) {
    public record Cartography(CartographyDefinition document, Supplier<AutoCloseable> retain) {}

    public PreparedSpatialRuntime(RuntimeMap world, AcousticRuntime acoustics,
            NavigationTransferData navigation, SpatialMetadata spatial) {
        this(world, acoustics, navigation, spatial, null);
    }

    public PreparedSpatialRuntime {
        Objects.requireNonNull(world); Objects.requireNonNull(acoustics);
        Objects.requireNonNull(navigation); Objects.requireNonNull(spatial);
    }
}

package net.methanium.veiled.infrastructure.world.preparation;

import java.util.Objects;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;

public record PreparedSpatialRuntime(RuntimeMap world, AcousticRuntime acoustics,
        NavigationTransferData navigation, SpatialMetadata spatial) {
    public PreparedSpatialRuntime {
        Objects.requireNonNull(world); Objects.requireNonNull(acoustics);
        Objects.requireNonNull(navigation); Objects.requireNonNull(spatial);
    }
}

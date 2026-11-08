package net.methanium.veiled.world;

import java.util.Objects;
import net.methanium.veiled.acoustic.AcousticRuntime;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.navigation.NavigationTransferData;

public record PreparedSpatialRuntime(RuntimeMap world, AcousticRuntime acoustics,
        NavigationTransferData navigation, SpatialMetadata spatial) {
    public PreparedSpatialRuntime {
        Objects.requireNonNull(world); Objects.requireNonNull(acoustics);
        Objects.requireNonNull(navigation); Objects.requireNonNull(spatial);
    }
}

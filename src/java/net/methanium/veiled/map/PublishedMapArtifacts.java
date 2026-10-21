package net.methanium.veiled.map;

import net.methanium.veiled.acoustic.AcousticTopology;
import net.methanium.veiled.navigation.NavigationGraph;

public record PublishedMapArtifacts(AcousticTopology acoustics, NavigationGraph navigation) {
    public PublishedMapArtifacts { java.util.Objects.requireNonNull(acoustics); java.util.Objects.requireNonNull(navigation); }
}

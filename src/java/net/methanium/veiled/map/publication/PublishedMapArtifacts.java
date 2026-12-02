package net.methanium.veiled.map.publication;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;

public record PublishedMapArtifacts(AcousticTopology acoustics, NavigationGraph navigation) {
    public PublishedMapArtifacts { java.util.Objects.requireNonNull(acoustics); java.util.Objects.requireNonNull(navigation); }
}

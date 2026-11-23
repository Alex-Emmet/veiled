package net.methanium.veiled.infrastructure.navigation.page;

import java.util.Objects;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;

public record NavigationArtifactIdentity(String rootHash, int formatVersion, String movementProfile) {
    public NavigationArtifactIdentity {
        if (!Objects.requireNonNull(rootHash).matches("[0-9a-f]{64}") || !PagedNavigationFile.supports(formatVersion)
                || !NavigationGraph.STANDARD_PLAYER.equals(movementProfile))
            throw new IllegalArgumentException("Invalid paged navigation artifact identity");
    }
}

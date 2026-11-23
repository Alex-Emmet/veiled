package net.methanium.veiled.infrastructure.navigation.storage;

import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;

public record NavigationMetadata(long artifactRevision, int formatVersion, String movementProfile,
        String contentHash, long encodedBytes, List<BlockPos> portals) {
    public static final String AUTHORED_PATH_SEMANTICS = "navigation-authored-paths-v1";

    public String compilationSemantics() {
        return formatVersion == net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile.FORMAT_VERSION
            ? AUTHORED_PATH_SEMANTICS : NavigationArtifactCodec.SEMANTICS;
    }

    public NavigationMetadata {
        if (artifactRevision < 0 || formatVersion <= 0 || encodedBytes <= 0 || !contentHash.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid navigation metadata");
        Objects.requireNonNull(movementProfile);
        portals = portals.stream().map(BlockPos::immutable).toList();
    }
}

package net.methanium.veiled.infrastructure.navigation.storage;

import java.util.List;
import net.methanium.veiled.spatial.navigation.format.NavigationArtifactHeader;
import java.util.Objects;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.core.BlockPos;

public record NavigationMetadata(long artifactRevision, int formatVersion, String movementProfile,
        String contentHash, long encodedBytes, List<BlockPos> portals) {
    public static final String ROUTED_OVERLAY_SEMANTICS = NavigationArtifactHeader.ROUTED_OVERLAY_SEMANTICS;
    public static final String AUTHORED_PATH_SEMANTICS = NavigationArtifactHeader.AUTHORED_PATH_SEMANTICS;
    public static final String SHARDED_ROUTED_SEMANTICS = NavigationArtifactHeader.SHARDED_ROUTED_SEMANTICS;

    public static final String STABLE_DESTINATION_SEMANTICS = "navigation-authored-paths-v4";
    public static final String CORRIDOR_PROOF_SEMANTICS = "navigation-authored-corridor-proof-v1";
    public static final String NODE_GATE_PROOF_SEMANTICS = "navigation-authored-corridor-proof-v2";
    public static final String CORRIDOR_ENVELOPE_SEMANTICS = "navigation-authored-corridor-proof-v5";
    public static final String ALL_APPROACHES_SEMANTICS = "navigation-all-approaches-v1/" + TraversalType.COST_MODEL_ID;
    public static final String INDEXED_CORRIDOR_ENVELOPE_SEMANTICS = "navigation-indexed-corridor-proof-v1/" + TraversalType.COST_MODEL_ID;

    public String compilationSemantics() {
        return compilationSemantics(formatVersion);
    }

    public static String compilationSemantics(int format) {
        return switch (format) {
            case PagedNavigationFile.STRAIGHT_PATH_FORMAT -> AUTHORED_PATH_SEMANTICS;
            case PagedNavigationFile.ROUTED_OVERLAY_FORMAT -> ROUTED_OVERLAY_SEMANTICS;
            case PagedNavigationFile.SHARDED_ROUTED_FORMAT -> SHARDED_ROUTED_SEMANTICS;
            case PagedNavigationFile.STABLE_DESTINATION_FORMAT, PagedNavigationFile.DESTINATION_HINTS_FORMAT,
                PagedNavigationFile.ROUTING_HIERARCHY_FORMAT, PagedNavigationFile.CROSSING_HIERARCHY_FORMAT,
                PagedNavigationFile.FORMAT_VERSION -> STABLE_DESTINATION_SEMANTICS;
            case NavigationArtifactCodec.FORMAT_VERSION, PagedNavigationFile.HISTORICAL_FORMAT -> NavigationArtifactCodec.SEMANTICS;
            case PagedNavigationFile.CORRIDOR_PROOF_FORMAT -> CORRIDOR_PROOF_SEMANTICS;
            case PagedNavigationFile.NODE_GATE_PROOF_FORMAT -> NODE_GATE_PROOF_SEMANTICS;
            case PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT -> CORRIDOR_ENVELOPE_SEMANTICS;
            case PagedNavigationFile.ALL_APPROACHES_FORMAT -> ALL_APPROACHES_SEMANTICS;
            case PagedNavigationFile.INDEXED_CORRIDOR_ENVELOPE_FORMAT -> INDEXED_CORRIDOR_ENVELOPE_SEMANTICS;
            default -> throw new IllegalArgumentException("Unsupported navigation format " + format);
        };
    }

    public NavigationMetadata {
        if (artifactRevision < 0 || formatVersion <= 0 || encodedBytes <= 0 || !contentHash.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid navigation metadata");
        Objects.requireNonNull(movementProfile);
        portals = portals.stream().map(BlockPos::immutable).toList();
    }
}

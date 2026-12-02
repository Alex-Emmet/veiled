package net.methanium.veiled.spatial.portal;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.spatial.SpatialContextId;

public record PortalProjectionKey(UUID matchId, SpatialContextId contextId, long contextSequence,
        long geometryRevision, long policyRevision, long audienceGeneration) {
    public PortalProjectionKey {
        Objects.requireNonNull(matchId);
        Objects.requireNonNull(contextId);
        if (contextSequence < 0 || geometryRevision < 0 || policyRevision < 0 || audienceGeneration < 0)
            throw new IllegalArgumentException("Invalid portal projection identity");
    }
}

package net.methanium.veiled.spatial;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.map.model.position.PositionTarget;

public record GuidanceTarget(SpatialContextId contextId, String targetId, long targetRevision,
        PositionTarget destination, boolean localOnly, UUID objectId) {
    public GuidanceTarget(SpatialContextId contextId, String targetId, long targetRevision, PositionTarget destination) {
        this(contextId, targetId, targetRevision, destination, false, null);
    }

    public GuidanceTarget(SpatialContextId contextId, String targetId, long targetRevision, PositionTarget destination,
            boolean localOnly) {
        this(contextId, targetId, targetRevision, destination, localOnly, null);
    }

    public GuidanceTarget {
        Objects.requireNonNull(contextId);
        Objects.requireNonNull(targetId);
        Objects.requireNonNull(destination);
        if (targetId.isBlank() || targetRevision < 0) throw new IllegalArgumentException("Invalid guidance target");
    }
}

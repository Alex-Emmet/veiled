package net.methanium.veiled.spatial;

import java.util.Objects;
import net.methanium.veiled.map.model.position.PositionTarget;

public record GuidanceTarget(SpatialContextId contextId, String targetId, long targetRevision,
        PositionTarget destination) {
    public GuidanceTarget {
        Objects.requireNonNull(contextId);
        Objects.requireNonNull(targetId);
        Objects.requireNonNull(destination);
        if (targetId.isBlank() || targetRevision < 0) throw new IllegalArgumentException("Invalid guidance target");
    }
}

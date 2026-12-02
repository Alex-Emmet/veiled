package net.methanium.veiled.spatial;

import java.util.Objects;
import net.methanium.veiled.position.boundary.BoundarySnapshot;

public record BoundaryUpdate(SpatialContextId contextId, long contextSequence, long boundaryRevision, BoundarySnapshot snapshot) {
    public BoundaryUpdate {
        Objects.requireNonNull(contextId);
        Objects.requireNonNull(snapshot);
        if (contextSequence < 0 || boundaryRevision < 0) throw new IllegalArgumentException("Negative boundary ordering");
    }
}

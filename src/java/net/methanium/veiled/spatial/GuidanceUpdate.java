package net.methanium.veiled.spatial;

import java.util.Objects;
import java.util.Optional;

public record GuidanceUpdate(SpatialContextId contextId, long contextSequence, long targetRevision,
        Optional<GuidanceTarget> target) {
    public GuidanceUpdate {
        Objects.requireNonNull(contextId);
        target = Objects.requireNonNull(target);
        if (contextSequence < 0 || targetRevision < 0) throw new IllegalArgumentException("Negative guidance revision");
        if (target.isPresent() && (!target.get().contextId().equals(contextId)
                || target.get().targetRevision() != targetRevision))
            throw new IllegalArgumentException("Guidance envelope mismatch");
    }
}

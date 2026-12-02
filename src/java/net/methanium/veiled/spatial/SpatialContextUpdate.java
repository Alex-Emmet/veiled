package net.methanium.veiled.spatial;

import java.util.Objects;
import java.util.Optional;

public record SpatialContextUpdate(long contextSequence, Optional<SpatialContextView> context) {
    public SpatialContextUpdate {
        if (contextSequence < 0) throw new IllegalArgumentException("Negative context sequence");
        context = Objects.requireNonNull(context);
    }
}

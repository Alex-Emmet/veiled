package net.methanium.veiled.spatial;

import java.util.Objects;
import java.util.UUID;

public record SpatialContextId(UUID value) {
    public SpatialContextId { Objects.requireNonNull(value); }
    public static SpatialContextId create() { return new SpatialContextId(UUID.randomUUID()); }
}

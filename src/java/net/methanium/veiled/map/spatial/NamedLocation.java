package net.methanium.veiled.map.spatial;

import java.util.Objects;
import net.methanium.veiled.map.model.position.PositionRegion;

public record NamedLocation(String id, String labelKey, PositionRegion target) {
    public NamedLocation {
        SpatialMetadata.requireId(id);
        Objects.requireNonNull(labelKey);
        if (labelKey.isBlank() || labelKey.length() > 256) throw new IllegalArgumentException("Invalid location label key");
        Objects.requireNonNull(target);
    }
}

package net.methanium.veiled.map.spatial;

import java.util.Objects;
import net.methanium.veiled.map.model.position.PositionRegion;

public record NamedLocation(String id, String labelKey, PositionRegion target) {
    public static final int MAX_LABEL_LENGTH = 256;

    public NamedLocation {
        SpatialMetadata.requireId(id);
        requireLabelKey(labelKey);
        Objects.requireNonNull(target);
    }

    public static void requireLabelKey(String labelKey) {
        Objects.requireNonNull(labelKey);
        if (labelKey.isBlank() || labelKey.length() > MAX_LABEL_LENGTH) throw new IllegalArgumentException("Invalid location label key");
    }
}

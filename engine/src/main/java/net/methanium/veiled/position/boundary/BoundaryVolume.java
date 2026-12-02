package net.methanium.veiled.position.boundary;

import net.methanium.veiled.map.model.geometry.PlayArea;

import java.util.Objects;

public record BoundaryVolume(
    String id,
    BoundaryReason reason,
    PlayArea geometry,
    VerticalPolicy verticalPolicy
) {
    public BoundaryVolume {
        Objects.requireNonNull(id);
        Objects.requireNonNull(reason);
        Objects.requireNonNull(geometry);
        Objects.requireNonNull(verticalPolicy);
        if (id.isBlank() || id.length() > BoundaryLimits.MAX_VOLUME_ID_CHARS)
            throw new IllegalArgumentException("Invalid boundary identity");
    }
}

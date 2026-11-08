package net.methanium.veiled.spatial;

import java.util.Objects;

public record SpatialContextView(SpatialContextId id, SpatialContextKind kind, String dimension,
        String mapId, long metadataRevision, long artifactRevision) {
    public SpatialContextView {
        Objects.requireNonNull(id);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(mapId);
        if (dimension.isBlank() || mapId.isBlank() || metadataRevision < 0 || artifactRevision < 0
                || artifactRevision > metadataRevision) throw new IllegalArgumentException("Invalid spatial context");
    }
}

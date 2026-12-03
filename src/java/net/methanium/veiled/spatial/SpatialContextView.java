package net.methanium.veiled.spatial;

import net.methanium.veiled.map.model.MapIds;

import java.util.Objects;

public record SpatialContextView(SpatialContextId id, SpatialContextKind kind, String dimension,
        String mapId, long metadataRevision, long artifactRevision, long navigationRevision) {
    public SpatialContextView(SpatialContextId id, SpatialContextKind kind, String dimension,
            String mapId, long metadataRevision, long artifactRevision) {
        this(id, kind, dimension, mapId, metadataRevision, artifactRevision, artifactRevision);
    }

    public SpatialContextView {
        Objects.requireNonNull(id);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(dimension);
        MapIds.require(mapId);
        if (dimension.isBlank() || metadataRevision < 0 || artifactRevision < 0 || navigationRevision < 0
                || artifactRevision > metadataRevision || navigationRevision > metadataRevision) {
            throw new IllegalArgumentException("Invalid spatial context");
        }
    }
}

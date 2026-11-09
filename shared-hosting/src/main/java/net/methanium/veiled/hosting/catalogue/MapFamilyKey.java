package net.methanium.veiled.hosting.catalogue;

import java.util.Objects;
import java.util.UUID;

public record MapFamilyKey(UUID catalogueId, String publisherId, String mapId) {
    public MapFamilyKey {
        Objects.requireNonNull(catalogueId);
        PackagePaths.requireId(publisherId);
        PackagePaths.requireId(mapId);
    }
}

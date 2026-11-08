package net.methanium.veiled.network.view;

import net.methanium.veiled.hosting.catalogue.PackagePaths;

public record CartographyDocumentKey(String sourceId, String mapId, String releaseIdentity, String sha256) {
    public CartographyDocumentKey {
        for (var id : new String[] {sourceId, mapId, releaseIdentity})
            if (id == null || id.isBlank() || id.length() > 256) throw new IllegalArgumentException("Invalid cartography identity");
        PackagePaths.requireHash(sha256);
    }
}

package net.methanium.veiled.hosting.catalogue.release;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;

public record InstalledMapSelection(String archiveSha256, String mapId, long metadataRevision,
        String worldTemplateId, long artifactRevision) {
    public InstalledMapSelection {
        PackagePaths.requireHash(archiveSha256);
        PackagePaths.requireId(mapId);
        PackagePaths.requireId(worldTemplateId);
        if (metadataRevision <= 0 || artifactRevision <= 0 || artifactRevision > metadataRevision) {
            throw new IllegalArgumentException("Invalid installed map revision");
        }
    }
}

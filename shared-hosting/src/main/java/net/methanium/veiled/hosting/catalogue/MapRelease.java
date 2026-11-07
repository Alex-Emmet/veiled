package net.methanium.veiled.hosting.catalogue;

import java.util.Objects;

public record MapRelease(String releaseId, String displayName, String description, int capacity,
        InstalledMapSelection selection, long archiveBytes, MapCompatibility compatibility, PackageFile preview) {
    public MapRelease {
        PackagePaths.requireId(releaseId);
        Objects.requireNonNull(selection);
        Objects.requireNonNull(compatibility);
        if (displayName == null || displayName.isBlank() || displayName.length() > 128 || description == null
                || description.length() > 4096 || capacity <= 0 || capacity > 1024 || archiveBytes <= 0
                || archiveBytes > PackageLimits.DEFAULT.maximumArchiveBytes()
                || displayName.codePoints().anyMatch(Character::isISOControl)
                || description.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n')) {
            throw new IllegalArgumentException("Invalid release descriptor");
        }
        if (preview != null && (!preview.path().equals("preview/cartography.bin")
                || preview.bytes() > 32L * 1024 * 1024)) throw new IllegalArgumentException("Invalid release preview");
    }
}

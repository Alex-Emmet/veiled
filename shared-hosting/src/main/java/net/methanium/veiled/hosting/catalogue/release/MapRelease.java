package net.methanium.veiled.hosting.catalogue.release;

import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaDescriptor;

import java.util.Objects;

public record MapRelease(String releaseId, String displayName, String description, int capacity,
        InstalledMapSelection selection, long archiveBytes, MapCompatibility compatibility, PackageFile preview,
        PanoramaDescriptor panorama, int wireVersion) {
    public MapRelease(String releaseId, String displayName, String description, int capacity, InstalledMapSelection selection,
            long archiveBytes, MapCompatibility compatibility, PackageFile preview) {
        this(releaseId, displayName, description, capacity, selection, archiveBytes, compatibility, preview, null, 1);
    }
    public MapRelease {
        if (wireVersion != 1 && wireVersion != 2 || wireVersion == 1 && panorama != null) throw new IllegalArgumentException("Invalid release version");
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

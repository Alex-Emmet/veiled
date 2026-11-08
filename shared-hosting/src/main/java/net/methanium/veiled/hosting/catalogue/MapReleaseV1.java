package net.methanium.veiled.hosting.catalogue;

public record MapReleaseV1(String releaseId, String displayName, String description, int capacity,
        InstalledMapSelection selection, long archiveBytes, MapCompatibility compatibility, PackageFile preview) {}

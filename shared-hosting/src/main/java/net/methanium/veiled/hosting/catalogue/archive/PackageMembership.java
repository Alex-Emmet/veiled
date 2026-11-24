package net.methanium.veiled.hosting.catalogue.archive;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

final class PackageMembership {
    private final PackageManifest manifest;
    private final String revision;
    private final Set<String> missing;
    private final String editorRegion;
    private final String matchRegion;
    private boolean editorRegionPresent;
    private boolean matchRegionPresent;

    PackageMembership(PackageManifest manifest) {
        this.manifest = manifest;
        revision = PackageManifest.revisionPath(manifest.worldTemplateId(), manifest.artifactRevision());
        missing = new HashSet<>(PackageManifest.requiredPaths(manifest.definitionPath(), revision));
        if (manifest.preview() != null) missing.add(manifest.preview().path());
        if (manifest.panorama() != null) missing.add(manifest.panorama().manifest().path());
        editorRegion = "payload/worlds/templates/" + revision + "/dimension/region/";
        matchRegion = "payload/worlds/match-templates/" + revision + "/dimension/region/";
    }

    void add(PackageFile entry) throws IOException {
        String path = entry.path();
        if (!PackageManifest.allowed(path, manifest.definitionPath(), revision, manifest.preview(), manifest.panorama()))
            throw new IOException("Invalid package membership: " + path);
        if (manifest.panorama() != null && path.equals(manifest.panorama().manifest().path()) && !entry.equals(manifest.panorama().manifest()))
            throw new IOException("Panorama manifest inventory mismatch");
        missing.remove(path);
        if (entry.bytes() > 0) {
            editorRegionPresent |= path.startsWith(editorRegion);
            matchRegionPresent |= path.startsWith(matchRegion);
        }
    }

    void finish() throws IOException {
        if (!missing.isEmpty() || !editorRegionPresent || !matchRegionPresent)
            throw new IOException("Missing required package artifact or region data");
    }
}

package net.methanium.veiled.hosting.catalogue.archive;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

final class PackageMembership {
    private final PackageManifest manifest;
    private final String revision;
    private final String navigation;
    private final Set<String> missing;
    private final String editorRegion;
    private final String matchRegion;
    private boolean editorRegionPresent;
    private boolean matchRegionPresent;
    private boolean cartographyPresent;

    PackageMembership(PackageManifest manifest) {
        this.manifest = manifest;
        revision = PackageManifest.revisionPath(manifest.worldTemplateId(), manifest.artifactRevision());
        navigation = PackageManifest.revisionPath(manifest.worldTemplateId(), manifest.encodedNavigationRevision());
        missing = new HashSet<>(PackageManifest.requiredPaths(manifest.definitionPath(), revision, navigation));
        if (manifest.hasPinnedNavigation()) {
            missing.add(PackageManifest.PINNED_SOURCE_PATH);
            missing.add(PackageManifest.NAVIGATION_RECEIPT_PATH);
        }
        if (manifest.hasRuntimePreparation()) missing.add(PackageManifest.RUNTIME_PREPARATION_PATH);
        if (manifest.preview() != null) {
            missing.add(manifest.preview().path());
            if (manifest.preview().paged()) missing.add(CartographyPreviewPages.TREE_PATH);
        }
        if (manifest.panorama() != null) missing.add(manifest.panorama().manifest().path());
        editorRegion = "payload/worlds/templates/" + revision + "/dimension/region/";
        matchRegion = "payload/worlds/match-templates/" + revision + "/dimension/region/";
    }

    void add(PackageFile entry) throws IOException {
        String path = entry.path();
        boolean pinnedNavigation = manifest.hasPinnedNavigation()
            && (path.equals(PackageManifest.PINNED_SOURCE_PATH) || path.equals(PackageManifest.NAVIGATION_RECEIPT_PATH));
        boolean cartography = hasCartographyArchive() && CartographyArchiveRef.archivePath(path, manifest.definitionPath());
        boolean preparation = manifest.hasRuntimePreparation() && path.equals(PackageManifest.RUNTIME_PREPARATION_PATH);
        if (cartography && cartographyPresent) throw new IOException("Duplicate cartography archive");
        if (!cartography && !pinnedNavigation && !preparation
                && !PackageManifest.allowed(path, manifest.definitionPath(), revision, navigation, manifest.preview(), manifest.panorama()))
            throw new IOException("Invalid package membership: " + path);
        cartographyPresent |= cartography;
        if (manifest.panorama() != null && path.equals(manifest.panorama().manifest().path()) && !entry.equals(manifest.panorama().manifest()))
            throw new IOException("Panorama manifest inventory mismatch");
        missing.remove(path);
        if (entry.bytes() > 0) {
            editorRegionPresent |= path.startsWith(editorRegion);
            matchRegionPresent |= path.startsWith(matchRegion);
        }
    }

    void finish() throws IOException {
        if (!missing.isEmpty() || !editorRegionPresent || !matchRegionPresent || hasCartographyArchive() != cartographyPresent)
            throw new IOException("Missing required package artifact or region data");
    }

    private boolean hasCartographyArchive() {
        return manifest.compatibility().mapSchema() == CartographyArchiveRef.MAP_SCHEMA;
    }
}

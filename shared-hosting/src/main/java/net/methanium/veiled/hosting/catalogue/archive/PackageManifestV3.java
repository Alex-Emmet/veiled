package net.methanium.veiled.hosting.catalogue.archive;

import net.methanium.veiled.hosting.catalogue.panorama.PanoramaDescriptor;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;

public record PackageManifestV3(String format, String mapId, long metadataRevision, long artifactRevision,
        String worldTemplateId, String definitionPath, String readinessProfile, MapCompatibility compatibility,
        PackageManifest.Inventory inventory, PackagePreview preview, PanoramaDescriptor panorama, Long navigationRevision) {}

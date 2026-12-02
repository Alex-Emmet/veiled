package net.methanium.veiled.hosting.catalogue.archive;

import net.methanium.veiled.hosting.catalogue.panorama.PanoramaDescriptor;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;

public record PackageManifestV2(String format, String mapId, long metadataRevision, long artifactRevision,
        String worldTemplateId, String definitionPath, String readinessProfile, MapCompatibility compatibility,
        java.util.List<PackageFile> files, PackagePreview preview, PanoramaDescriptor panorama) {}

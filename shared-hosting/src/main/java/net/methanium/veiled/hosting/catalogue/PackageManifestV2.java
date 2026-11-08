package net.methanium.veiled.hosting.catalogue;

public record PackageManifestV2(String format, String mapId, long metadataRevision, long artifactRevision,
        String worldTemplateId, String definitionPath, String readinessProfile, MapCompatibility compatibility,
        java.util.List<PackageFile> files, PackagePreview preview, PanoramaDescriptor panorama) {}

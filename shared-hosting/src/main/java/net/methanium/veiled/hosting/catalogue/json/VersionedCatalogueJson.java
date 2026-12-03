package net.methanium.veiled.hosting.catalogue.json;

import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifestV1;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifestV2;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifestV3;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.hosting.catalogue.release.MapReleaseV1;
import net.methanium.veiled.hosting.catalogue.release.MapReleaseV2;
import net.methanium.veiled.hosting.catalogue.release.MapReleaseV3;

import com.google.gson.JsonObject;
import java.io.IOException;

public final class VersionedCatalogueJson {
    public static final String RELEASE_V2 = "veiled-map-release-v2";
    public static final String RELEASE_V3 = "veiled-map-release-v3";
    private VersionedCatalogueJson() {}

    public static MapRelease decodeRelease(JsonObject json) throws IOException {
        try {
        if (!json.has("format")) {
            var v = StrictJson.decode(json, MapReleaseV1.class);
            return new MapRelease(v.releaseId(), v.displayName(), v.description(), v.capacity(), v.selection(), v.archiveBytes(), v.compatibility(), v.preview());
        }
        if (formatIs(json, RELEASE_V3)) {
            var v = StrictJson.decode(json, MapReleaseV3.class);
            return new MapRelease(v.releaseId(), v.displayName(), v.description(), v.capacity(), v.selection(), v.archiveBytes(), v.compatibility(), v.preview(), v.panorama(), 3);
        }
        requireFormat(json, RELEASE_V2);
        var v = StrictJson.decode(json, MapReleaseV2.class);
        return new MapRelease(v.releaseId(), v.displayName(), v.description(), v.capacity(), v.selection(), v.archiveBytes(), v.compatibility(), v.preview(), v.panorama(), 2);
        } catch (RuntimeException invalid) { throw new IOException("Invalid release descriptor", invalid); }
    }

    public static PackageManifest decodePackage(JsonObject json) throws IOException {
        try {
        if (formatIs(json, PackageManifest.FORMAT)) {
            var v = StrictJson.decode(json, PackageManifestV1.class);
            return new PackageManifest(v.format(), v.mapId(), v.metadataRevision(), v.artifactRevision(), v.worldTemplateId(),
                v.definitionPath(), v.readinessProfile(), v.compatibility(), v.files(), v.preview());
        }
        if (formatIs(json, PackageManifest.FORMAT_V3)) {
            var v = StrictJson.decode(json, PackageManifestV3.class);
            return new PackageManifest(v.format(), v.mapId(), v.metadataRevision(), v.artifactRevision(), v.worldTemplateId(),
                v.definitionPath(), v.readinessProfile(), v.compatibility(), java.util.List.of(), v.preview(), v.panorama(), v.inventory(), v.navigationRevision());
        }
        requireFormat(json, PackageManifest.FORMAT_V2);
        var v = StrictJson.decode(json, PackageManifestV2.class);
        return new PackageManifest(v.format(), v.mapId(), v.metadataRevision(), v.artifactRevision(), v.worldTemplateId(),
            v.definitionPath(), v.readinessProfile(), v.compatibility(), v.files(), v.preview(), v.panorama());
        } catch (RuntimeException invalid) { throw new IOException("Invalid package descriptor", invalid); }
    }

    public static JsonObject releaseJson(MapRelease v) {
        Object wire = switch (v.wireVersion()) {
            case 1 -> new MapReleaseV1(v.releaseId(), v.displayName(), v.description(), v.capacity(), v.selection(), v.archiveBytes(), v.compatibility(), v.preview());
            case 2 -> new MapReleaseV2(RELEASE_V2, v.releaseId(), v.displayName(), v.description(), v.capacity(), v.selection(), v.archiveBytes(), v.compatibility(), v.preview(), v.panorama());
            case 3 -> new MapReleaseV3(RELEASE_V3, v.releaseId(), v.displayName(), v.description(), v.capacity(), v.selection(), v.archiveBytes(), v.compatibility(), v.preview(), v.panorama());
            default -> throw new IllegalArgumentException("Unsupported release version");
        };
        return StrictJson.GSON.toJsonTree(wire).getAsJsonObject();
    }

    public static JsonObject packageJson(PackageManifest v) {
        Object wire = switch (v.format()) {
            case PackageManifest.FORMAT -> new PackageManifestV1(v.format(), v.mapId(), v.metadataRevision(), v.artifactRevision(), v.worldTemplateId(), v.definitionPath(), v.readinessProfile(), v.compatibility(), v.files(), v.preview());
            case PackageManifest.FORMAT_V2 -> new PackageManifestV2(v.format(), v.mapId(), v.metadataRevision(), v.artifactRevision(), v.worldTemplateId(), v.definitionPath(), v.readinessProfile(), v.compatibility(), v.files(), v.preview(), v.panorama());
            case PackageManifest.FORMAT_V3 -> new PackageManifestV3(v.format(), v.mapId(), v.metadataRevision(), v.artifactRevision(), v.worldTemplateId(), v.definitionPath(), v.readinessProfile(), v.compatibility(), v.inventory(), v.preview(), v.panorama(), v.navigationRevision());
            default -> throw new IllegalArgumentException("Unsupported package version");
        };
        return StrictJson.GSON.toJsonTree(wire).getAsJsonObject();
    }

    private static void requireFormat(JsonObject json, String expected) throws IOException {
        if (!formatIs(json, expected)) throw new IOException("Unsupported catalogue format");
    }

    private static boolean formatIs(JsonObject json, String expected) {
        var format = json.get("format");
        return format != null && format.isJsonPrimitive() && format.getAsJsonPrimitive().isString() && format.getAsString().equals(expected);
    }
}

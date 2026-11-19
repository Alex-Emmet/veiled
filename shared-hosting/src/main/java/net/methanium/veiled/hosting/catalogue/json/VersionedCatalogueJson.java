package net.methanium.veiled.hosting.catalogue.json;

import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifestV1;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifestV2;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.hosting.catalogue.release.MapReleaseV1;
import net.methanium.veiled.hosting.catalogue.release.MapReleaseV2;

import com.google.gson.JsonObject;
import java.io.IOException;

public final class VersionedCatalogueJson {
    public static final String RELEASE_V2 = "veiled-map-release-v2";
    private VersionedCatalogueJson() {}

    public static MapRelease decodeRelease(JsonObject json) throws IOException {
        try {
        if (!json.has("format")) {
            var v = StrictJson.decode(json, MapReleaseV1.class);
            return new MapRelease(v.releaseId(), v.displayName(), v.description(), v.capacity(), v.selection(), v.archiveBytes(), v.compatibility(), v.preview());
        }
        requireFormat(json, RELEASE_V2);
        var v = StrictJson.decode(json, MapReleaseV2.class);
        return new MapRelease(v.releaseId(), v.displayName(), v.description(), v.capacity(), v.selection(), v.archiveBytes(), v.compatibility(), v.preview(), v.panorama(), 2);
        } catch (RuntimeException invalid) { throw new IOException("Invalid release descriptor", invalid); }
    }

    public static PackageManifest decodePackage(JsonObject json) throws IOException {
        try {
        if (json.has("format") && json.get("format").isJsonPrimitive() && json.getAsJsonPrimitive("format").isString()
                && PackageManifest.FORMAT.equals(json.get("format").getAsString())) {
            var v = StrictJson.decode(json, PackageManifestV1.class);
            return new PackageManifest(v.format(), v.mapId(), v.metadataRevision(), v.artifactRevision(), v.worldTemplateId(),
                v.definitionPath(), v.readinessProfile(), v.compatibility(), v.files(), v.preview());
        }
        requireFormat(json, PackageManifest.FORMAT_V2);
        var v = StrictJson.decode(json, PackageManifestV2.class);
        return new PackageManifest(v.format(), v.mapId(), v.metadataRevision(), v.artifactRevision(), v.worldTemplateId(),
            v.definitionPath(), v.readinessProfile(), v.compatibility(), v.files(), v.preview(), v.panorama());
        } catch (RuntimeException invalid) { throw new IOException("Invalid package descriptor", invalid); }
    }

    public static JsonObject releaseJson(MapRelease v) {
        Object wire = v.wireVersion() == 1
            ? new MapReleaseV1(v.releaseId(), v.displayName(), v.description(), v.capacity(), v.selection(), v.archiveBytes(), v.compatibility(), v.preview())
            : new MapReleaseV2(RELEASE_V2, v.releaseId(), v.displayName(), v.description(), v.capacity(), v.selection(), v.archiveBytes(), v.compatibility(), v.preview(), v.panorama());
        return StrictJson.GSON.toJsonTree(wire).getAsJsonObject();
    }

    public static JsonObject packageJson(PackageManifest v) {
        Object wire = v.format().equals(PackageManifest.FORMAT)
            ? new PackageManifestV1(v.format(), v.mapId(), v.metadataRevision(), v.artifactRevision(), v.worldTemplateId(), v.definitionPath(), v.readinessProfile(), v.compatibility(), v.files(), v.preview())
            : new PackageManifestV2(v.format(), v.mapId(), v.metadataRevision(), v.artifactRevision(), v.worldTemplateId(), v.definitionPath(), v.readinessProfile(), v.compatibility(), v.files(), v.preview(), v.panorama());
        return StrictJson.GSON.toJsonTree(wire).getAsJsonObject();
    }

    private static void requireFormat(JsonObject json, String expected) throws IOException {
        var format = json.get("format");
        if (format == null || !format.isJsonPrimitive() || !format.getAsJsonPrimitive().isString() || !format.getAsString().equals(expected))
            throw new IOException("Unsupported catalogue format");
    }
}

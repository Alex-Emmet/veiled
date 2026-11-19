package net.methanium.veiled.hosting.catalogue.archive;

import net.methanium.veiled.hosting.catalogue.panorama.PanoramaDescriptor;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifest;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public record PackageManifest(String format, String mapId, long metadataRevision, long artifactRevision,
        String worldTemplateId, String definitionPath, String readinessProfile, MapCompatibility compatibility,
        List<PackageFile> files, PackagePreview preview, PanoramaDescriptor panorama) {
    public static final String FORMAT = "veiled-map-package-v1";
    public static final String FORMAT_V2 = "veiled-map-package-v2";
    public static final String READINESS = "veiled-precompiled-match-v1";

    public PackageManifest(String format, String mapId, long metadataRevision, long artifactRevision, String worldTemplateId,
            String definitionPath, String readinessProfile, MapCompatibility compatibility, List<PackageFile> files, PackagePreview preview) {
        this(format, mapId, metadataRevision, artifactRevision, worldTemplateId, definitionPath, readinessProfile, compatibility, files, preview, null);
    }

    public PackageManifest {
        PackagePaths.requireId(mapId);
        PackagePaths.requireId(worldTemplateId);
        Objects.requireNonNull(compatibility);
        if ((!FORMAT.equals(format) && !FORMAT_V2.equals(format)) || FORMAT.equals(format) && panorama != null
                || !READINESS.equals(readinessProfile) || metadataRevision <= 0
                || artifactRevision <= 0 || artifactRevision > metadataRevision
                || !("payload/maps/" + mapId + "/map.json").equals(definitionPath)) {
            throw new IllegalArgumentException("Invalid package identity");
        }
        files = List.copyOf(files);
        if (files.isEmpty() || files.size() >= PackageLimits.DEFAULT.maximumFiles()) throw new IllegalArgumentException("Invalid inventory size");
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(worldTemplateId.getBytes(StandardCharsets.UTF_8));
        String revision = encoded + "/revisions/" + artifactRevision;
        var names = new HashSet<String>();
        var folded = new HashSet<String>();
        long expanded = 0;
        for (PackageFile file : files) {
            String path = file.path();
            if (!names.add(path) || !folded.add(path.toLowerCase(Locale.ROOT)) || !allowed(path, definitionPath, revision, preview, panorama)) {
                throw new IllegalArgumentException("Invalid package membership");
            }
            if (file.bytes() > PackageLimits.DEFAULT.maximumFileBytes()
                    || file.bytes() > PackageLimits.DEFAULT.maximumExpandedBytes() - expanded) throw new IllegalArgumentException("Package size limit");
            expanded += file.bytes();
        }
        for (String required : List.of(definitionPath, "payload/worlds/acoustics/" + revision + ".bin",
                "payload/worlds/navigation/" + revision + ".bin", "payload/worlds/templates/" + revision + "/stem",
                "payload/worlds/templates/" + revision + "/manifest.json", "payload/worlds/match-templates/" + revision + "/stem",
                "payload/worlds/match-templates/" + revision + "/manifest.json")) {
            if (!names.contains(required)) throw new IllegalArgumentException("Missing required artifact");
        }
        for (String kind : List.of("templates", "match-templates")) {
            String region = "payload/worlds/" + kind + "/" + revision + "/dimension/region/";
            if (files.stream().noneMatch(file -> file.path().startsWith(region) && file.bytes() > 0)) {
                throw new IllegalArgumentException("Missing region data");
            }
        }
        if (preview != null && !names.contains(preview.path())) throw new IllegalArgumentException("Missing preview");
        if (panorama != null && !files.contains(panorama.manifest())) throw new IllegalArgumentException("Missing panorama manifest");
    }

    private static boolean allowed(String path, String definition, String revision, PackagePreview preview, PanoramaDescriptor panorama) {
        if (panorama != null && (path.equals(panorama.manifest().path()) || PanoramaManifest.FACE_ORDER.stream()
                .anyMatch(face -> path.equals(panorama.root() + "faces/" + face.toLowerCase(Locale.ROOT) + ".png")))) return true;
        if (path.equals(definition) || path.equals("payload/worlds/acoustics/" + revision + ".bin")
                || path.equals("payload/worlds/navigation/" + revision + ".bin")
                || preview != null && path.equals(preview.path()) || path.equals("preview/thumbnail.png")) return true;
        for (String kind : List.of("templates", "match-templates")) {
            String prefix = "payload/worlds/" + kind + "/" + revision + "/";
            if (!path.startsWith(prefix)) continue;
            String relative = path.substring(prefix.length());
            if (relative.equals("manifest.json") || relative.equals("stem")
                    || relative.matches("dimension/data/minecraft/(chunk_tickets|raids|world_border)\\.dat")
                    || relative.matches("dimension/(region|entities|poi)/r\\.-?[0-9]+\\.-?[0-9]+\\.mca")
                    || relative.matches("dimension/(region|entities|poi)/c\\.-?[0-9]+\\.-?[0-9]+\\.mcc")) return true;
        }
        return false;
    }
}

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
        List<PackageFile> files, PackagePreview preview, PanoramaDescriptor panorama, Inventory inventory, Long navigationRevision) {
    public static final String FORMAT = "veiled-map-package-v1";
    public static final String FORMAT_V2 = "veiled-map-package-v2";
    public static final String FORMAT_V3 = "veiled-map-package-v3";
    public static final String INVENTORY_PATH = "package.inventory";
    public static final String READINESS = "veiled-precompiled-match-v1";
    public static final String PINNED_READINESS = "veiled-precompiled-match-pinned-v1";
    public static final String PREPARATION_READINESS = "veiled-precompiled-match-preparation-v1";
    public static final String PINNED_PREPARATION_READINESS = "veiled-precompiled-match-pinned-preparation-v1";
    public static final String RUNTIME_PREPARATION_PATH = "payload/preparation/runtime.bin";
    public static final String PINNED_SOURCE_PATH = "payload/navigation/source.jsonl";
    public static final String NAVIGATION_RECEIPT_PATH = "payload/navigation/receipt.json";

    public PackageManifest(String format, String mapId, long metadataRevision, long artifactRevision, String worldTemplateId,
            String definitionPath, String readinessProfile, MapCompatibility compatibility, List<PackageFile> files, PackagePreview preview) {
        this(format, mapId, metadataRevision, artifactRevision, worldTemplateId, definitionPath, readinessProfile, compatibility, files, preview, null);
    }

    public PackageManifest(String format, String mapId, long metadataRevision, long artifactRevision, String worldTemplateId,
            String definitionPath, String readinessProfile, MapCompatibility compatibility, List<PackageFile> files,
            PackagePreview preview, PanoramaDescriptor panorama) {
        this(format, mapId, metadataRevision, artifactRevision, worldTemplateId, definitionPath, readinessProfile,
            compatibility, files, preview, panorama, null);
    }

    public PackageManifest(String format, String mapId, long metadataRevision, long artifactRevision, String worldTemplateId,
            String definitionPath, String readinessProfile, MapCompatibility compatibility, List<PackageFile> files,
            PackagePreview preview, PanoramaDescriptor panorama, Inventory inventory) {
        this(format, mapId, metadataRevision, artifactRevision, worldTemplateId, definitionPath, readinessProfile,
            compatibility, files, preview, panorama, inventory, null);
    }

    public record Inventory(long records, long bytes, String sha256, long payloadBytes) {
        public Inventory {
            PackagePaths.requireHash(sha256);
            if (records <= 0 || bytes <= 0 || payloadBytes <= 0 || bytes > Long.MAX_VALUE - payloadBytes)
                throw new IllegalArgumentException("Invalid package inventory descriptor");
        }
    }

    public PackageManifest {
        PackagePaths.requireId(mapId);
        PackagePaths.requireId(worldTemplateId);
        Objects.requireNonNull(compatibility);
        boolean streamed = FORMAT_V3.equals(format);
        int navigation = compatibility.navigationFormat();
        boolean requiresPinnedNavigation = navigation >= 9 && navigation <= MapCompatibility.CORRIDOR_ENVELOPE_NAVIGATION_FORMAT
            || navigation == MapCompatibility.ALL_APPROACHES_NAVIGATION_FORMAT
            || navigation == MapCompatibility.INDEXED_CORRIDOR_ENVELOPE_NAVIGATION_FORMAT;
        boolean preparation = PREPARATION_READINESS.equals(readinessProfile) || PINNED_PREPARATION_READINESS.equals(readinessProfile);
        boolean pinned = PINNED_READINESS.equals(readinessProfile) || PINNED_PREPARATION_READINESS.equals(readinessProfile);
        boolean supportedReadiness = (READINESS.equals(readinessProfile) || PREPARATION_READINESS.equals(readinessProfile)) && !requiresPinnedNavigation
            || streamed && pinned && (navigation == 8 || requiresPinnedNavigation);
        if ((!streamed && !FORMAT.equals(format) && !FORMAT_V2.equals(format)) || FORMAT.equals(format) && panorama != null
                || streamed != (inventory != null)
                || !supportedReadiness
                || (navigationRevision != null) != (compatibility.productRevisionFormat() != null)
                || navigationRevision != null && (!streamed || !pinned || navigationRevision < 1
                    || navigationRevision == artifactRevision || navigationRevision > metadataRevision
                    || compatibility.productRevisionFormat() != MapCompatibility.PRODUCT_REVISION_FORMAT)
                || preparation && !streamed
                || preparation != (compatibility.runtimePreparationFormat() != null)
                || preview != null && preview.paged() && (!streamed || compatibility.mapSchema() != CartographyArchiveRef.MAP_SCHEMA)
                || metadataRevision <= 0
                || artifactRevision <= 0 || artifactRevision > metadataRevision
                || !("payload/maps/" + mapId + "/map.json").equals(definitionPath)) {
            throw new IllegalArgumentException("Invalid package identity");
        }
        files = List.copyOf(files);
        if (streamed != files.isEmpty()) throw new IllegalArgumentException("Invalid inventory representation");
        if (!streamed) validateLegacy(files, definitionPath, revisionPath(worldTemplateId, artifactRevision),
            preview, panorama, compatibility.mapSchema());
    }

    public boolean hasPinnedNavigation() {
        return PINNED_READINESS.equals(readinessProfile) || PINNED_PREPARATION_READINESS.equals(readinessProfile);
    }

    public long encodedNavigationRevision() {
        return navigationRevision == null ? artifactRevision : navigationRevision;
    }

    public boolean hasRuntimePreparation() { return compatibility.runtimePreparationFormat() != null; }

    private static void validateLegacy(List<PackageFile> files, String definitionPath, String revision,
            PackagePreview preview, PanoramaDescriptor panorama, int mapSchema) {
        var names = new HashSet<String>();
        var folded = new HashSet<String>();
        long expanded = 0;
        int archives = 0;
        for (PackageFile file : files) {
            String path = file.path();
            boolean archive = CartographyArchiveRef.archivePath(path, definitionPath);
            if (archive) archives++;
            boolean permitted = archive ? mapSchema == CartographyArchiveRef.MAP_SCHEMA
                : allowed(path, definitionPath, revision, preview, panorama);
            if (!names.add(path) || !folded.add(path.toLowerCase(Locale.ROOT)) || !permitted) {
                throw new IllegalArgumentException("Invalid package membership");
            }
            if (file.bytes() > Long.MAX_VALUE - expanded) throw new IllegalArgumentException("Package inventory size overflow");
            expanded += file.bytes();
        }
        if (archives != (mapSchema == CartographyArchiveRef.MAP_SCHEMA ? 1 : 0))
            throw new IllegalArgumentException("Invalid cartography artifact inventory");
        for (String required : requiredPaths(definitionPath, revision)) {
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

    static String revisionPath(String worldTemplateId, long revision) {
        String template = Base64.getUrlEncoder().withoutPadding().encodeToString(worldTemplateId.getBytes(StandardCharsets.UTF_8));
        return template + "/revisions/" + revision;
    }

    static List<String> requiredPaths(String definition, String revision) {
        return requiredPaths(definition, revision, revision);
    }

    static List<String> requiredPaths(String definition, String revision, String navigation) {
        return List.of(definition, "payload/worlds/acoustics/" + revision + ".bin",
            "payload/worlds/navigation/" + navigation + ".bin", "payload/worlds/templates/" + revision + "/stem",
            "payload/worlds/templates/" + revision + "/manifest.json", "payload/worlds/match-templates/" + revision + "/stem",
            "payload/worlds/match-templates/" + revision + "/manifest.json");
    }

    static boolean allowed(String path, String definition, String revision, PackagePreview preview, PanoramaDescriptor panorama) {
        return allowed(path, definition, revision, revision, preview, panorama);
    }

    static boolean allowed(String path, String definition, String revision, String navigation, PackagePreview preview,
            PanoramaDescriptor panorama) {
        if (panorama != null && (path.equals(panorama.manifest().path()) || PanoramaManifest.FACE_ORDER.stream()
                .anyMatch(face -> path.equals(panorama.root() + "faces/" + face.toLowerCase(Locale.ROOT) + ".png")))) return true;
        if (path.equals(definition) || path.equals("payload/worlds/acoustics/" + revision + ".bin")
                || path.equals("payload/worlds/navigation/" + navigation + ".bin")
                || preview != null && (path.equals(preview.path())
                    || preview.paged() && path.equals(CartographyPreviewPages.TREE_PATH))
                || path.equals("preview/thumbnail.png")) return true;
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

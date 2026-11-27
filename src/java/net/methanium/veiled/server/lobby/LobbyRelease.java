package net.methanium.veiled.server.lobby;

import java.util.*;
import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventory;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;

public record LobbyRelease(String releaseId, int format, String movementProfile,
        MapDefinition definition, LobbyArtifactInventory inventory, MapCompatibility compatibility,
        String primaryAdapterPolicy, LobbyContentRequirements contentRequirements, UUID publicationId,
        CartographyArchiveRef cartographyArchive) {
    public static final int LEGACY_FORMAT = 1;
    public static final int HOST_FORMAT = 2;
    public static final int CONTENT_FORMAT = 3;
    public static final int PATH_SOURCE_FORMAT = 4;
    public static final int BOUND_PATH_SOURCE_FORMAT = 5;
    public static final int PUBLICATION_FORMAT = 6;
    public static final int CARTOGRAPHY_ARCHIVE_FORMAT = 7;
    public static final int PAGED_INVENTORY_FORMAT = 8;
    public static final int FORMAT = PAGED_INVENTORY_FORMAT;

    public LobbyRelease(String releaseId, int format, String movementProfile,
            MapDefinition definition, List<Artifact> artifacts) {
        this(releaseId, format, movementProfile, definition, artifacts, null, null, null);
    }

    public LobbyRelease(String releaseId, int format, String movementProfile, MapDefinition definition,
            List<Artifact> artifacts, MapCompatibility compatibility, String primaryAdapterPolicy,
            LobbyContentRequirements contentRequirements) {
        this(releaseId, format, movementProfile, definition, artifacts, compatibility, primaryAdapterPolicy,
            contentRequirements, null, null);
    }

    public LobbyRelease(String releaseId, int format, String movementProfile, MapDefinition definition,
            List<Artifact> artifacts, MapCompatibility compatibility, String primaryAdapterPolicy,
            LobbyContentRequirements contentRequirements, UUID publicationId, CartographyArchiveRef cartographyArchive) {
        this(releaseId, format, movementProfile, definition, new LobbyArtifactInventory.Inline(artifacts),
            compatibility, primaryAdapterPolicy, contentRequirements, publicationId, cartographyArchive);
    }

    public List<Artifact> artifacts() {
        if (inventory instanceof LobbyArtifactInventory.Inline inline) return inline.rows();
        throw new IllegalStateException("Paged lobby inventory requires a cursor");
    }

    public static Artifact cartographyArtifact(CartographyArchiveRef archive) {
        var file = archive.packageFile("release.json");
        return new Artifact(file.path(), file.bytes(), file.sha256());
    }

    public boolean hasPinnedNavigation() {
        return inventory instanceof LobbyArtifactInventory.Paged paged ? paged.pinnedNavigation() : artifacts().stream().anyMatch(artifact -> artifact.path().equals(PackageManifest.PINNED_SOURCE_PATH));
    }
    public static boolean validId(String id) {
        return id != null && id.matches("[a-z0-9][a-z0-9._-]{0,254}");
    }
    public record Artifact(String path, long length, String sha256) {
        public Artifact {
            path = PackagePaths.requireCanonical(path);
            sha256 = PackagePaths.requireHash(sha256);
            if (length < 0) throw new IllegalArgumentException("Negative lobby artifact length");
        }
    }
    private static int sourceSchema(int format) {
        return switch (format) {
            case PAGED_INVENTORY_FORMAT, CARTOGRAPHY_ARCHIVE_FORMAT, PUBLICATION_FORMAT, BOUND_PATH_SOURCE_FORMAT -> 11;
            case PATH_SOURCE_FORMAT -> 10;
            default -> 9;
        };
    }

    public LobbyRelease {
        if (!validId(releaseId) || format < LEGACY_FORMAT || format > FORMAT
                || movementProfile == null || !movementProfile.matches("[a-z0-9][a-z0-9._-]{0,127}")
                || definition.kind() != MapKind.LOBBY || definition.schemaVersion() != MapDefinition.CURRENT_SCHEMA
                || definition.revision() <= 0 || definition.artifactRevision() <= 0)
            throw new IllegalArgumentException("Incompatible lobby release");
        if (format == LEGACY_FORMAT && (compatibility != null || primaryAdapterPolicy != null)
                || format != LEGACY_FORMAT && (compatibility == null
                    || !movementProfile.equals(compatibility.movementProfile())
                    || compatibility.mapSchema() != sourceSchema(format)
                    || primaryAdapterPolicy == null || !primaryAdapterPolicy.matches("[a-z0-9][a-z0-9._-]{0,127}"))
                || (format >= CONTENT_FORMAT) != (contentRequirements != null)) {
            throw new IllegalArgumentException("Invalid lobby release compatibility");
        }
        Objects.requireNonNull(inventory);
        if ((format == PAGED_INVENTORY_FORMAT) != (inventory instanceof LobbyArtifactInventory.Paged))
            throw new IllegalArgumentException("Invalid lobby inventory representation");
        boolean source;
        boolean receipt;
        Artifact archiveArtifact;
        if (inventory instanceof LobbyArtifactInventory.Inline inline) {
            var artifacts = inline.rows();
            if (new HashSet<>(artifacts.stream().map(artifact -> artifact.path().toLowerCase(Locale.ROOT)).toList()).size() != artifacts.size())
                throw new IllegalArgumentException("Invalid lobby inventory");
            source = artifacts.stream().anyMatch(artifact -> artifact.path().equals(PackageManifest.PINNED_SOURCE_PATH));
            receipt = artifacts.stream().anyMatch(artifact -> artifact.path().equals(PackageManifest.NAVIGATION_RECEIPT_PATH));
            archiveArtifact = cartographyArchive != null && artifacts.contains(cartographyArtifact(cartographyArchive))
                ? cartographyArtifact(cartographyArchive) : null;
        } else {
            var paged = (LobbyArtifactInventory.Paged) inventory;
            source = receipt = paged.pinnedNavigation();
            archiveArtifact = paged.cartography();
        }
        if ((format >= PUBLICATION_FORMAT) != (publicationId != null) || source != receipt || source && publicationId == null)
            throw new IllegalArgumentException("Invalid lobby publication binding");
        if (cartographyArchive == null && archiveArtifact != null
                || format >= CARTOGRAPHY_ARCHIVE_FORMAT && definition.hasCartography()
                || cartographyArchive != null && (format < CARTOGRAPHY_ARCHIVE_FORMAT
                    || !cartographyArtifact(cartographyArchive).equals(archiveArtifact))) {
            throw new IllegalArgumentException("Invalid lobby cartography archive binding");
        }
    }
}

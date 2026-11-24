package net.methanium.veiled.server.lobby;

import java.util.*;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;

public record LobbyRelease(String releaseId, int format, String movementProfile,
        MapDefinition definition, List<Artifact> artifacts, MapCompatibility compatibility,
        String primaryAdapterPolicy, LobbyContentRequirements contentRequirements) {
    public static final int LEGACY_FORMAT = 1;
    public static final int HOST_FORMAT = 2;
    public static final int CONTENT_FORMAT = 3;
    public static final int PATH_SOURCE_FORMAT = 4;
    public static final int BOUND_PATH_SOURCE_FORMAT = 5;
    public static final int FORMAT = BOUND_PATH_SOURCE_FORMAT;

    public LobbyRelease(String releaseId, int format, String movementProfile,
            MapDefinition definition, List<Artifact> artifacts) {
        this(releaseId, format, movementProfile, definition, artifacts, null, null, null);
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
            case BOUND_PATH_SOURCE_FORMAT -> 11;
            case PATH_SOURCE_FORMAT -> 10;
            default -> 9;
        };
    }

    public LobbyRelease {
        if (!validId(releaseId) || format < LEGACY_FORMAT || format > BOUND_PATH_SOURCE_FORMAT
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
        artifacts = List.copyOf(artifacts);
        if (artifacts.isEmpty() || new HashSet<>(artifacts.stream().map(artifact -> artifact.path().toLowerCase(Locale.ROOT)).toList()).size() != artifacts.size())
            throw new IllegalArgumentException("Invalid lobby inventory");
    }
}

package net.methanium.veiled.server.lobby;

import java.util.*;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;

public record LobbyRelease(String releaseId, int format, String movementProfile,
        MapDefinition definition, List<Artifact> artifacts) {
    public static final int FORMAT = 1;
    public record Artifact(String path, long length, String sha256) {
        public Artifact {
            path = PackagePaths.requireCanonical(path);
            sha256 = PackagePaths.requireHash(sha256);
            if (length < 0) throw new IllegalArgumentException("Negative lobby artifact length");
        }
    }
    public LobbyRelease {
        if (releaseId == null || !releaseId.matches("[a-z0-9][a-z0-9._-]*") || format != FORMAT
                || !NavigationGraph.STANDARD_PLAYER.equals(movementProfile)
                || definition.kind() != MapKind.LOBBY || definition.schemaVersion() != MapDefinition.CURRENT_SCHEMA
                || definition.revision() <= 0 || definition.artifactRevision() <= 0)
            throw new IllegalArgumentException("Incompatible lobby release");
        artifacts = List.copyOf(artifacts);
        if (artifacts.isEmpty() || new HashSet<>(artifacts.stream().map(artifact -> artifact.path().toLowerCase(Locale.ROOT)).toList()).size() != artifacts.size())
            throw new IllegalArgumentException("Invalid lobby inventory");
    }
}

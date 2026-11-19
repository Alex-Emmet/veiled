package net.methanium.veiled.server.lobby;

import java.util.*;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;

public record LobbyRelease(String releaseId, int format, String movementProfile,
        MapDefinition definition, List<Artifact> artifacts) {
    public static final int FORMAT = 1;
    public record Artifact(String path, long length, String sha256) {
        public Artifact {
            var relative = java.nio.file.Path.of(path);
            if (path.isBlank() || relative.isAbsolute() || relative.startsWith("..")
                    || !relative.normalize().toString().equals(path) || path.contains("\\")
                    || length < 0 || !sha256.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid lobby artifact");
        }
    }
    public LobbyRelease {
        if (releaseId == null || !releaseId.matches("[a-z0-9][a-z0-9._-]*") || format != FORMAT
                || !NavigationGraph.STANDARD_PLAYER.equals(movementProfile)
                || definition.kind() != MapKind.LOBBY || definition.schemaVersion() != MapDefinition.CURRENT_SCHEMA
                || definition.revision() <= 0 || definition.artifactRevision() <= 0)
            throw new IllegalArgumentException("Incompatible lobby release");
        artifacts = List.copyOf(artifacts);
        if (artifacts.isEmpty() || new HashSet<>(artifacts.stream().map(Artifact::path).toList()).size() != artifacts.size())
            throw new IllegalArgumentException("Invalid lobby inventory");
    }
}

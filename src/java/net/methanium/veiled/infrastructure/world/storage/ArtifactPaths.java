package net.methanium.veiled.infrastructure.world.storage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public final class ArtifactPaths {
    private ArtifactPaths() {}

    public static Path recoveryDirectory(Path root, String recoveryId) {
        if (recoveryId == null || !recoveryId.matches("[a-f0-9-]+")) throw new IllegalArgumentException("Invalid recovery ID");
        return root.resolve("recovery").resolve("abandoned").resolve(recoveryId);
    }

    public static Path revision(Path root, String templateId, long revision) {
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(templateId.getBytes(StandardCharsets.UTF_8));
        return root.resolve(encoded).resolve("revisions").resolve(revision + ".bin");
    }

    public static Set<Long> revisions(Path root, String templateId) throws IOException {
        Path revisions = revision(root, templateId, 0).getParent();
        if (!Files.isDirectory(revisions)) return Set.of();
        try (var paths = Files.list(revisions)) {
            return paths.filter(Files::isRegularFile).map(path -> path.getFileName().toString())
                .filter(name -> name.endsWith(".bin")).map(name -> name.substring(0, name.length() - 4))
                .map(name -> { try { return Long.parseLong(name); } catch (NumberFormatException ignored) { return null; } })
                .filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
        }
    }
}

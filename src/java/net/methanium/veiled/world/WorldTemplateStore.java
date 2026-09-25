package net.methanium.veiled.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;

public final class WorldTemplateStore {
    public record TemplateDescriptor(Path dimension, String stemSourceId) {}

    private final Path root;

    public WorldTemplateStore(Path root) {
        this.root = root;
    }

    public boolean exists(String id, long revision) {
        Path path = revisionPath(id, revision);
        return Files.isDirectory(path.resolve("dimension")) && Files.isRegularFile(path.resolve("stem"));
    }

    public TemplateDescriptor require(String id, long revision) {
        Path path = revisionPath(id, revision);
        if (!exists(id, revision)) throw new IllegalStateException("Template revision is unavailable: " + id + "@" + revision);
        try {
            return new TemplateDescriptor(path.resolve("dimension"), Files.readString(path.resolve("stem")).trim());
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read template revision " + id + "@" + revision, exception);
        }
    }

    public void publish(String id, long revision, Path sourceDimension, String stemSourceId) {
        Path target = revisionPath(id, revision);
        Path staging = target.resolveSibling(target.getFileName() + ".staging-" + java.util.UUID.randomUUID());
        if (Files.exists(target)) throw new IllegalStateException("Template revision already exists: " + id + "@" + revision);
        try {
            if (!Files.isDirectory(sourceDimension.resolve("region"))) {
                throw new IllegalArgumentException("Runtime contains no region data");
            }
            Files.createDirectories(staging);
            copyTree(sourceDimension, staging.resolve("dimension"));
            Files.writeString(staging.resolve("stem"), stemSourceId);
            Files.createDirectories(target.getParent());
            try {
                Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(staging, target);
            }
        } catch (IOException failure) {
            try { deleteTree(staging); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw new IllegalStateException("Could not publish template revision " + id + "@" + revision, failure);
        } catch (RuntimeException failure) {
            try { deleteTree(staging); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public void delete(String id, long revision) {
        try { deleteTree(revisionPath(id, revision)); }
        catch (IOException exception) { throw new IllegalStateException("Could not delete template revision " + id + "@" + revision, exception); }
    }

    private Path revisionPath(String id, long revision) {
        String encoded = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
            id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return root.resolve(encoded).resolve("revisions").resolve(Long.toString(revision));
    }

    private static void copyTree(Path source, Path target) throws IOException {
        try (var paths = Files.walk(source)) {
            for (Path path : paths.toList()) {
                Path destination = target.resolve(source.relativize(path));
                if (Files.isDirectory(path)) Files.createDirectories(destination);
                else Files.copy(path, destination);
            }
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}

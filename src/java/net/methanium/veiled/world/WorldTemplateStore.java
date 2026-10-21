package net.methanium.veiled.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import java.util.TreeSet;

public final class WorldTemplateStore {
    public record TemplateDescriptor(Path dimension, String stemSourceId) {}
    public record TemplateValidation(boolean valid, String reason) {}

    private final Path root;
    private final Set<Path> activeStaging = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public WorldTemplateStore(Path root) {
        this.root = root;
    }
    public WorldTemplateStore matchVariants() { return new WorldTemplateStore(root.resolveSibling("match-templates")); }

    public boolean exists(String id, long revision) {
        Path path = revisionPath(id, revision);
        return Files.isDirectory(path.resolve("dimension")) && Files.isRegularFile(path.resolve("stem"));
    }

    public boolean hasManifest(String id, long revision) {
        return Files.exists(revisionPath(id, revision).resolve("manifest.json"), java.nio.file.LinkOption.NOFOLLOW_LINKS);
    }

    public TemplateDescriptor require(String id, long revision) {
        Path path = revisionPath(id, revision);
        if (!exists(id, revision)) throw net.methanium.veiled.server.VeiledOperationException.validation(
            "error.veiled.map.publish_blocked", java.util.List.of(new net.methanium.veiled.map.validation.ValidationIssue(
                net.methanium.veiled.map.validation.IssueSeverity.ERROR, "map.world.template_missing", "worldTemplateId",
                java.util.List.of(id, Long.toString(revision)))));
        try {
            return new TemplateDescriptor(path.resolve("dimension"), Files.readString(path.resolve("stem")).trim());
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read template revision " + id + "@" + revision, exception);
        }
    }

    public TemplateValidation validate(String id, long revision) { return validate(id, revision, false); }

    public TemplateValidation validate(String id, long revision, boolean verifyHashes) {
        try {
            TemplateManifest.validate(revisionPath(id, revision), id, revision, verifyHashes);
            return new TemplateValidation(true, "");
        } catch (IOException | RuntimeException failure) {
            return new TemplateValidation(false, revisionPath(id, revision) + ": " + failure.getMessage());
        }
    }

    public void publish(String id, long revision, Path sourceDimension, String stemSourceId) {
        publish(id, revision, sourceDimension, stemSourceId, () -> false);
    }

    public void publish(String id, long revision, Path sourceDimension, String stemSourceId, java.util.function.BooleanSupplier cancelled) {
        Path target = revisionPath(id, revision);
        Path staging = target.resolveSibling(target.getFileName() + ".staging-" + java.util.UUID.randomUUID());
        if (Files.exists(target)) throw new IllegalStateException("Template revision already exists: " + id + "@" + revision);
        activeStaging.add(staging);
        try {
            if (!Files.isDirectory(sourceDimension.resolve("region"))) {
                throw new IllegalArgumentException("Runtime contains no region data");
            }
            DurableFiles.createDirectories(staging);
            FileTreeOps.copyTree(sourceDimension, staging.resolve("dimension"), cancelled);
            Files.writeString(staging.resolve("stem"), stemSourceId);
            TemplateManifest.write(staging, id, revision, stemSourceId);
            TemplateManifest.validate(staging, id, revision, true);
            DurableFiles.forceTree(staging);
            DurableFiles.createDirectories(target.getParent());
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Template publication cancelled");
            try {
                Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(staging, target);
            }
            DurableFiles.forceDirectory(target.getParent());
        } catch (IOException failure) {
            try { deleteTree(staging); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw new IllegalStateException("Could not publish template revision " + id + "@" + revision, failure);
        } catch (RuntimeException failure) {
            try { deleteTree(staging); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        } finally {
            activeStaging.remove(staging);
        }
    }

    public void cleanupOrphanedStaging() {
        if (!Files.isDirectory(root)) return;
        try (var entries = Files.walk(root, 3)) {
            for (var path : entries.filter(path -> path.getFileName().toString().matches("[0-9]+\\.staging-.*")).toList()) {
                if (!activeStaging.contains(path)) deleteTree(path);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Could not clean abandoned template staging directories", failure);
        }
    }

    public void delete(String id, long revision) {
        try { deleteTree(revisionPath(id, revision)); }
        catch (IOException exception) { throw new IllegalStateException("Could not delete template revision " + id + "@" + revision, exception); }
    }

    public Set<Long> revisions(String id) {
        Path directory = revisionsRoot(id);
        if (!Files.isDirectory(directory)) return Set.of();
        try (var entries = Files.list(directory)) {
            Set<Long> revisions = new TreeSet<>();
            for (Path entry : (Iterable<Path>) entries::iterator) {
                if (!Files.isDirectory(entry)) continue;
                try { revisions.add(Long.parseLong(entry.getFileName().toString())); }
                catch (NumberFormatException ignored) { }
            }
            return Set.copyOf(revisions);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not enumerate template " + id, failure);
        }
    }

    private Path templateRoot(String id) {
        String encoded = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
            id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return root.resolve(encoded);
    }

    private Path revisionsRoot(String id) {
        return templateRoot(id).resolve("revisions");
    }

    private Path revisionPath(String id, long revision) {
        return revisionsRoot(id).resolve(Long.toString(revision));
    }

    private static void deleteTree(Path root) throws IOException {
        FileTreeOps.deleteTree(root);
    }
}

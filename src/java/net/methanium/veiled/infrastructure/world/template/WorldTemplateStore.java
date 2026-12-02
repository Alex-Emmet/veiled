package net.methanium.veiled.infrastructure.world.template;

import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;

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
    private final boolean readOnly;
    private final Set<Path> activeStaging = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public WorldTemplateStore(Path root) {
        this(root, false);
    }
    private WorldTemplateStore(Path root, boolean readOnly) {
        this.root = root;
        this.readOnly = readOnly;
    }
    public static WorldTemplateStore readOnly(Path root) { return new WorldTemplateStore(root, true); }
    public WorldTemplateStore matchVariants() { return new WorldTemplateStore(root.resolveSibling("match-templates"), readOnly); }
    private void requireWritable() {
        if (readOnly) throw new IllegalStateException("Installed world sources are read-only");
    }

    public Path recoveryDirectory(String recoveryId) {
        if (recoveryId == null || !recoveryId.matches("[a-f0-9-]+")) throw new IllegalArgumentException("Invalid recovery ID");
        return root.resolve("recovery").resolve("abandoned").resolve(recoveryId);
    }

    public boolean exists(String id, long revision) {
        Path path = revisionPath(id, revision);
        return Files.isDirectory(path.resolve("dimension")) && Files.isRegularFile(path.resolve("stem"));
    }

    public boolean hasRevisionDirectory(String id) { return Files.isDirectory(revisionsRoot(id)); }

    public boolean hasManifest(String id, long revision) {
        return Files.exists(revisionPath(id, revision).resolve("manifest.json"), java.nio.file.LinkOption.NOFOLLOW_LINKS);
    }

    public TemplateDescriptor require(String id, long revision) {
        Path path = revisionPath(id, revision);
        if (!exists(id, revision)) throw net.methanium.veiled.server.runtime.VeiledOperationException.validation(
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
        return validate(id, revision, verifyHashes, new IoCancellation());
    }

    public TemplateValidation validate(String id, long revision, boolean verifyHashes,
            IoCancellation cancellation) {
        try {
            TemplateManifest.validate(revisionPath(id, revision), id, revision, verifyHashes, cancellation);
            return new TemplateValidation(true, "");
        } catch (java.util.concurrent.CancellationException cancelled) {
            throw cancelled;
        } catch (IOException | RuntimeException failure) {
            return new TemplateValidation(false, revisionPath(id, revision) + ": " + failure.getMessage());
        }
    }

    public void publish(String id, long revision, Path sourceDimension, String stemSourceId) {
        publish(id, revision, sourceDimension, stemSourceId, () -> false);
    }

    public void publish(String id, long revision, Path sourceDimension, String stemSourceId, java.util.function.BooleanSupplier cancelled) {
        var cancellation = new IoCancellation(cancelled);
        requireWritable();
        Path target = revisionPath(id, revision);
        Path staging = target.resolveSibling(target.getFileName() + ".staging-" + java.util.UUID.randomUUID());
        if (Files.exists(target)) throw new IllegalStateException("Template revision already exists: " + id + "@" + revision);
        activeStaging.add(staging);
        try {
            cancellation.check();
            if (!Files.isDirectory(sourceDimension.resolve("region"))) {
                throw new IllegalArgumentException("Runtime contains no region data");
            }
            requireRegionData(sourceDimension);
            DurableFiles.createDirectories(staging);
            FileTreeOps.copyTree(sourceDimension, staging.resolve("dimension"), cancellation::requested);
            Files.writeString(staging.resolve("stem"), stemSourceId);
            TemplateManifest.write(staging, id, revision, stemSourceId, cancellation);
            TemplateManifest.validate(staging, id, revision, true, cancellation);
            DurableFiles.forceTree(staging, cancellation);
            DurableFiles.createDirectories(target.getParent());
            cancellation.check();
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

    private static void requireRegionData(Path dimension) throws IOException {
        Path region = dimension.resolve("region");
        if (!Files.isDirectory(region)) throw new IOException("Template has no region directory");
        try (var files = Files.list(region)) {
            boolean found;
            try {
                found = files.anyMatch(path -> {
                    try {
                        return Files.isRegularFile(path) && path.getFileName().toString().endsWith(".mca")
                            && Files.size(path) > 0;
                    } catch (IOException failure) {
                        throw new java.io.UncheckedIOException(failure);
                    }
                });
            } catch (java.io.UncheckedIOException failure) {
                throw failure.getCause();
            }
            if (!found) throw new IOException("Template contains no nonempty region files");
        }
    }

    public void cleanupOrphanedStaging() {
        requireWritable();
        if (!Files.isDirectory(root)) return;
        try (var entries = Files.walk(root, 3)) {
            for (var path : entries.filter(path -> path.getFileName().toString().matches("[0-9]+\\.staging-.*")).toList()) {
                if (activeStaging.contains(path)) continue;
                try { quarantineStaging(path); }
                catch (IOException failure) {
                    net.methanium.veiled.Veiled.LOGGER.error(
                        "Could not quarantine interrupted template staging directory {}; it was retained", path, failure);
                }
            }
        } catch (IOException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Could not inspect interrupted template staging directories under {}; they were retained", root, failure);
        }
    }

    private void quarantineStaging(Path staging) throws IOException {
        Path revisions = staging.getParent();
        Path encodedTemplate = revisions == null ? null : revisions.getParent();
        if (encodedTemplate == null || !encodedTemplate.getParent().equals(root)) return;
        String templateId;
        try {
            templateId = new String(java.util.Base64.getUrlDecoder().decode(encodedTemplate.getFileName().toString()),
                java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformedId) {
            templateId = encodedTemplate.getFileName().toString();
        }
        String name = staging.getFileName().toString();
        String revision = name.substring(0, name.indexOf(".staging-"));
        Path recovery = root.resolve("recovery").resolve("staging")
            .resolve(encodedTemplate.getFileName().toString()).resolve(name);
        if (Files.exists(recovery)) return;
        var reason = new com.google.gson.JsonObject();
        reason.addProperty("templateId", templateId);
        reason.addProperty("revision", revision);
        reason.addProperty("originalPath", staging.toString());
        reason.addProperty("reason", "Interrupted template publication");
        Path marker = staging.resolve("recovery.json");
        Files.writeString(marker, new com.google.gson.Gson().toJson(reason),
            java.nio.charset.StandardCharsets.UTF_8);
        DurableFiles.forceFile(marker);
        DurableFiles.forceDirectory(staging);
        DurableFiles.createDirectories(recovery.getParent());
        try {
            Files.move(staging, recovery, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
            Files.move(staging, recovery);
        }
        DurableFiles.forceDirectory(recovery.getParent());
        DurableFiles.forceDirectory(revisions);
    }

    public void delete(String id, long revision) {
        requireWritable();
        try { deleteTree(revisionPath(id, revision)); }
        catch (IOException exception) { throw new IllegalStateException("Could not delete template revision " + id + "@" + revision, exception); }
    }

    public void quarantine(String id, long revision, Path destination) {
        requireWritable();
        moveToRecovery(revisionPath(id, revision), destination);
    }

    private static void moveToRecovery(Path source, Path destination) {
        try {
            if (!Files.exists(source)) {
                if (Files.exists(destination)) {
                    DurableFiles.forceDirectory(destination.getParent());
                    DurableFiles.forceDirectory(source.getParent());
                    removeEmptyRevisionDirectory(source.getParent());
                }
                return;
            }
            if (Files.exists(destination)) throw new IOException("Recovery destination already exists: " + destination);
            DurableFiles.createDirectories(destination.getParent());
            try {
                Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(source, destination);
            }
            DurableFiles.forceDirectory(destination.getParent());
            DurableFiles.forceDirectory(source.getParent());
            removeEmptyRevisionDirectory(source.getParent());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not quarantine template artifact " + source, failure);
        }
    }

    private static void removeEmptyRevisionDirectory(Path directory) throws IOException {
        try {
            if (Files.deleteIfExists(directory)) DurableFiles.forceDirectory(directory.getParent());
        }
        catch (java.nio.file.DirectoryNotEmptyException ignored) { }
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

    public Path revisionPath(String id, long revision) {
        return revisionsRoot(id).resolve(Long.toString(revision));
    }

    private static void deleteTree(Path root) throws IOException {
        FileTreeOps.deleteTree(root);
    }
}

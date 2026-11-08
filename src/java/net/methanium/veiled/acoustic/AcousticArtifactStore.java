package net.methanium.veiled.acoustic;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Base64;

public final class AcousticArtifactStore {
    private final Path root;
    private final boolean readOnly;

    public Path worldRoot() { return root.toAbsolutePath().normalize().getParent(); }
    public AcousticArtifactStore(Path root) { this(root, false); }
    private AcousticArtifactStore(Path root, boolean readOnly) { this.root = root; this.readOnly = readOnly; }
    public static AcousticArtifactStore readOnly(Path root) { return new AcousticArtifactStore(root, true); }
    private void requireWritable() {
        if (readOnly) throw new IllegalStateException("Installed acoustic sources are read-only");
    }
    public net.methanium.veiled.navigation.NavigationArtifactStore navigationArtifacts() {
        return readOnly ? net.methanium.veiled.navigation.NavigationArtifactStore.readOnly(root.resolveSibling("navigation"))
            : new net.methanium.veiled.navigation.NavigationArtifactStore(root.resolveSibling("navigation"));
    }
    public Path recoveryDirectory(String recoveryId) {
        if (recoveryId == null || !recoveryId.matches("[a-f0-9-]+")) throw new IllegalArgumentException("Invalid recovery ID");
        return root.resolve("recovery").resolve("abandoned").resolve(recoveryId);
    }

    public boolean exists(String templateId, long revision) { return Files.isRegularFile(path(templateId, revision)); }
    public java.util.Set<Long> revisions(String templateId) {
        Path revisions = path(templateId, 0).getParent();
        if (!Files.isDirectory(revisions)) return java.util.Set.of();
        try (var paths = Files.list(revisions)) {
            return paths.filter(Files::isRegularFile).map(path -> path.getFileName().toString())
                .filter(name -> name.endsWith(".bin")).map(name -> name.substring(0, name.length() - 4))
                .map(name -> { try { return Long.parseLong(name); } catch (NumberFormatException ignored) { return null; } })
                .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toUnmodifiableSet());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not enumerate acoustics for " + templateId, failure);
        }
    }
    public boolean hasRevisions(String templateId) { return !revisions(templateId).isEmpty(); }

    public AcousticTopology load(String templateId, long revision) {
        try {
            if (Files.size(path(templateId, revision)) > 512L * 1024 * 1024)
                throw new IOException("Acoustic artifact exceeds maximum encoded size");
        } catch (IOException failure) { throw new IllegalStateException("Cannot read acoustic artifact", failure); }
        try (var input = Files.newInputStream(path(templateId, revision))) {
            return AcousticTopologyCodec.read(input);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not load acoustics " + templateId + "@" + revision + ": " + failure.getMessage(), failure);
        }
    }

    public void save(String templateId, long revision, AcousticTopology topology) {
        requireWritable();
        Path target = path(templateId, revision);
        Path staging = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            net.methanium.veiled.world.DurableFiles.createDirectories(target.getParent());
            try (var output = Files.newOutputStream(staging)) { AcousticTopologyCodec.write(output, topology); }
            net.methanium.veiled.world.DurableFiles.replace(staging, target);
        } catch (IOException failure) {
            try { Files.deleteIfExists(staging); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw new IllegalStateException("Could not publish acoustics " + templateId + "@" + revision, failure);
        }
    }

    public void delete(String templateId, long revision) {
        requireWritable();
        try { Files.deleteIfExists(path(templateId, revision)); }
        catch (IOException failure) { throw new IllegalStateException("Could not delete acoustic artifact", failure); }
    }

    public void quarantine(String templateId, long revision, Path destination) {
        requireWritable();
        moveToRecovery(path(templateId, revision), destination);
    }

    private static void moveToRecovery(Path source, Path destination) {
        try {
            if (!Files.exists(source)) {
                if (Files.exists(destination)) {
                    net.methanium.veiled.world.DurableFiles.forceDirectory(destination.getParent());
                    net.methanium.veiled.world.DurableFiles.forceDirectory(source.getParent());
                }
                return;
            }
            if (Files.exists(destination)) throw new IOException("Recovery destination already exists: " + destination);
            net.methanium.veiled.world.DurableFiles.createDirectories(destination.getParent());
            try {
                Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(source, destination);
            }
            net.methanium.veiled.world.DurableFiles.forceDirectory(destination.getParent());
            net.methanium.veiled.world.DurableFiles.forceDirectory(source.getParent());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not quarantine acoustic artifact " + source, failure);
        }
    }

    public Path path(String templateId, long revision) {
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(templateId.getBytes(StandardCharsets.UTF_8));
        return root.resolve(encoded).resolve("revisions").resolve(revision + ".bin");
    }
}

package net.methanium.veiled.infrastructure.acoustic.storage;

import net.methanium.veiled.infrastructure.world.storage.ArtifactPaths;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCodec;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;

import java.io.IOException;
import java.nio.file.*;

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
    public net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore navigationArtifacts() {
        return readOnly ? net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore.readOnly(root.resolveSibling("navigation"))
            : new net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore(root.resolveSibling("navigation"));
    }
    public Path recoveryDirectory(String recoveryId) {
        return ArtifactPaths.recoveryDirectory(root, recoveryId);
    }

    public boolean exists(String templateId, long revision) { return Files.isRegularFile(path(templateId, revision)); }
    public java.util.Set<Long> revisions(String templateId) {
        try { return ArtifactPaths.revisions(root, templateId); }
        catch (IOException failure) {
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
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.createDirectories(target.getParent());
            try (var output = Files.newOutputStream(staging)) { AcousticTopologyCodec.write(output, topology); }
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.replace(staging, target);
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
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.quarantine(source, destination);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not quarantine acoustic artifact " + source, failure);
        }
    }

    public Path path(String templateId, long revision) {
        return ArtifactPaths.revision(root, templateId, revision);
    }
}

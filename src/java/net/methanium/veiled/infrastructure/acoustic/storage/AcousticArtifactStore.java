package net.methanium.veiled.infrastructure.acoustic.storage;

import net.methanium.veiled.infrastructure.world.storage.ArtifactPaths;
import net.methanium.veiled.infrastructure.world.storage.CancellationInputStream;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.acoustic.geometry.InvalidAcousticArtifactException;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCodec;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;

import java.io.IOException;
import java.nio.file.*;

public final class AcousticArtifactStore {
    private final Path root;
    private final boolean readOnly;
    private final NavigationArtifactStore navigation;

    public Path worldRoot() { return root.toAbsolutePath().normalize().getParent(); }
    public AcousticArtifactStore(Path root) { this(root, false); }
    private AcousticArtifactStore(Path root, boolean readOnly) {
        this.root = root;
        this.readOnly = readOnly;
        var navigationRoot = root.resolveSibling("navigation");
        navigation = readOnly ? NavigationArtifactStore.readOnly(navigationRoot) : new NavigationArtifactStore(navigationRoot);
    }
    public static AcousticArtifactStore readOnly(Path root) { return new AcousticArtifactStore(root, true); }
    private void requireWritable() {
        if (readOnly) throw new IllegalStateException("Installed acoustic sources are read-only");
    }
    public NavigationArtifactStore navigationArtifacts() { return navigation; }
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
            return load(templateId, revision, new IoCancellation());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not load acoustics " + templateId + "@" + revision + ": " + failure.getMessage(), failure);
        }
    }

    public AcousticTopology load(String templateId, long revision, IoCancellation cancellation) throws IOException {
        cancellation.check();
        Path source = path(templateId, revision);
        if (Files.size(source) > 512L * 1024 * 1024)
            throw new InvalidAcousticArtifactException("Acoustic artifact exceeds maximum encoded size");
        try (var input = new CancellationInputStream(Files.newInputStream(source), cancellation::check)) {
            return AcousticTopologyCodec.read(input, cancellation::check);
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

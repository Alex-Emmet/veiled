package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import net.methanium.veiled.infrastructure.world.storage.ArtifactPaths;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

import java.nio.file.*;
import java.io.IOException;

public final class NavigationArtifactStore {
    private final Path root;
    private final boolean readOnly;
    public NavigationArtifactStore(Path root) { this(root, false); }
    private NavigationArtifactStore(Path root, boolean readOnly) { this.root = root; this.readOnly = readOnly; }
    public static NavigationArtifactStore readOnly(Path root) { return new NavigationArtifactStore(root, true); }
    private void requireWritable() {
        if (readOnly) throw new IllegalStateException("Installed navigation sources are read-only");
    }
    public Path recoveryDirectory(String recoveryId) {
        return ArtifactPaths.recoveryDirectory(root, recoveryId);
    }
    public boolean exists(String template, long revision) { return Files.isRegularFile(path(template, revision)); }
    public java.util.Set<Long> revisions(String template) {
        try { return ArtifactPaths.revisions(root, template); }
        catch (IOException failure) {
            throw new IllegalStateException("Could not enumerate navigation for " + template, failure);
        }
    }
    public boolean hasRevisions(String template) { return !revisions(template).isEmpty(); }
    public boolean hasCurrentFormat(String template, long revision) {
        try (var input = Files.newInputStream(path(template, revision))) {
            return NavigationArtifactCodec.hasCurrentHeader(input);
        } catch (IOException unreadable) {
            return false;
        }
    }

    public LoadedNavigationArtifact loadArtifact(String template, long revision) throws IOException {
        return loadArtifact(template, revision, () -> {});
    }

    public LoadedNavigationArtifact loadArtifact(String template, long revision, IoCancellation cancellation) throws IOException {
        return loadArtifact(template, revision, cancellation::check);
    }

    private LoadedNavigationArtifact loadArtifact(String template, long revision, Runnable checkpoint) throws IOException {
        var admission = NavigationAdmission.SERVER;
        try (var encoded = NavigationBytes.read(path(template, revision), admission, null, checkpoint)) {
            var artifact = NavigationArtifactCodec.decode(encoded, false, admission, NavigationArtifactCodec.DEFAULT_POLICY, null, checkpoint);
            if (artifact.graph().revision() != revision) {
                artifact.close();
                throw new InvalidNavigationArtifactException("Navigation revision mismatch");
            }
            return artifact;
        }
    }

    public long save(String template, long revision, NavigationGraph graph) {
        requireWritable();
        if (graph.revision() != revision) throw new IllegalArgumentException("Navigation revision mismatch");
        Path target = path(template, revision), staging = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            byte[] bytes = NavigationArtifactCodec.encode(graph);
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.createDirectories(target.getParent());
            Files.write(staging, bytes);
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.replace(staging, target);
            return bytes.length;
        } catch (IOException failure) {
            try { Files.deleteIfExists(staging); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw new IllegalStateException("Could not publish navigation", failure);
        }
    }
    public void delete(String template, long revision) {
        requireWritable();
        try { Files.deleteIfExists(path(template, revision)); }
        catch (IOException failure) { throw new IllegalStateException("Could not delete navigation", failure); }
    }
    public void quarantine(String template, long revision, Path destination) {
        requireWritable();
        Path source = path(template, revision);
        try {
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.quarantine(source, destination);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not quarantine navigation artifact", failure);
        }
    }
    public Path path(String template, long revision) {
        return ArtifactPaths.revision(root, template, revision);
    }
}

package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.util.List;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

public final class StagedNavigationArtifact implements AutoCloseable {
    private final Path path;
    private final long revision;
    private final long length;

    private final List<ValidationIssue> issues;
    private final String pathDigest;
    private final String destinationDigest;
    private final String compilationFingerprint;
    private final net.methanium.veiled.map.navigation.PathNetworkDefinition paths;

    StagedNavigationArtifact(Path path, long revision, List<ValidationIssue> issues, NavigationValidationInput input) throws IOException {
        this.path = path;
        this.issues = List.copyOf(issues);
        this.pathDigest = input.pathDigest();
        this.destinationDigest = NavigationValidationReceipt.digestDestinations(input.destinations());
        this.compilationFingerprint = input.compilationFingerprint();
        this.paths = input.paths();
        this.revision = revision;
        this.length = Files.size(path);
    }

    public PathPreviewStore readPathPreview(Runnable checkpoint) throws IOException {
        return PathPreviewReader.read(path, paths, pathDigest, compilationFingerprint, checkpoint);
    }

    public List<ValidationIssue> issues() { return issues; }

    public boolean matches(long expectedRevision, NavigationValidationInput input) {
        return revision == expectedRevision && pathDigest.equals(input.pathDigest())
            && compilationFingerprint.equals(input.compilationFingerprint())
            && destinationDigest.equals(NavigationValidationReceipt.digestDestinations(input.destinations()));
    }

    long promote(Path target, long expectedRevision) throws IOException {
        if (revision != expectedRevision) throw new IllegalArgumentException("Navigation revision mismatch");
        DurableFiles.createDirectories(target.getParent());
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Navigation revision already exists: " + target);
        DurableFiles.replace(path, target);
        return length;
    }

    @Override public void close() throws IOException { Files.deleteIfExists(path); }
}

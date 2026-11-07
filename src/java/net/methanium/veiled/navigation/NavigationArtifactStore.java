package net.methanium.veiled.navigation;

import java.nio.file.*;
import java.io.IOException;
import java.util.Base64;
import java.nio.charset.StandardCharsets;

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
        if (recoveryId == null || !recoveryId.matches("[a-f0-9-]+")) throw new IllegalArgumentException("Invalid recovery ID");
        return root.resolve("recovery").resolve("abandoned").resolve(recoveryId);
    }
    public boolean exists(String template, long revision) { return Files.isRegularFile(path(template, revision)); }
    public java.util.Set<Long> revisions(String template) {
        Path revisions = path(template, 0).getParent();
        if (!Files.isDirectory(revisions)) return java.util.Set.of();
        try (var paths = Files.list(revisions)) {
            return paths.filter(Files::isRegularFile).map(path -> path.getFileName().toString())
                .filter(name -> name.endsWith(".bin")).map(name -> name.substring(0, name.length() - 4))
                .map(name -> { try { return Long.parseLong(name); } catch (NumberFormatException ignored) { return null; } })
                .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toUnmodifiableSet());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not enumerate navigation for " + template, failure);
        }
    }
    public boolean hasRevisions(String template) { return !revisions(template).isEmpty(); }
    public NavigationGraph load(String template, long revision) {
        return loadArtifact(template, revision).graph();
    }
    public LoadedNavigationArtifact loadArtifact(String template, long revision) {
        try {
            Path path = path(template, revision);
            if (Files.size(path) > NavigationArtifactCodec.MAX_BYTES) throw new IOException("Navigation artifact is too large");
            byte[] encoded = Files.readAllBytes(path);
            var graph = NavigationArtifactCodec.decode(encoded);
            if (graph.revision() != revision) throw new IOException("Navigation revision mismatch");
            return new LoadedNavigationArtifact(graph, encoded, NavigationArtifactCodec.hash(encoded));
        } catch (IOException failure) { throw new IllegalStateException("Could not load navigation " + template + "@" + revision, failure); }
    }
    public long save(String template, long revision, NavigationGraph graph) {
        requireWritable();
        if (graph.revision() != revision) throw new IllegalArgumentException("Navigation revision mismatch");
        Path target = path(template, revision), staging = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            byte[] bytes = NavigationArtifactCodec.encode(graph);
            net.methanium.veiled.world.DurableFiles.createDirectories(target.getParent());
            Files.write(staging, bytes);
            net.methanium.veiled.world.DurableFiles.replace(staging, target);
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
            if (!Files.exists(source)) {
                if (Files.exists(destination)) {
                    net.methanium.veiled.world.DurableFiles.forceDirectory(destination.getParent());
                    net.methanium.veiled.world.DurableFiles.forceDirectory(source.getParent());
                }
                return;
            }
            if (Files.exists(destination)) throw new IOException("Recovery destination already exists: " + destination);
            net.methanium.veiled.world.DurableFiles.createDirectories(destination.getParent());
            try { Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException ignored) { Files.move(source, destination); }
            net.methanium.veiled.world.DurableFiles.forceDirectory(destination.getParent());
            net.methanium.veiled.world.DurableFiles.forceDirectory(source.getParent());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not quarantine navigation artifact", failure);
        }
    }
    private Path path(String template, long revision) {
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(template.getBytes(StandardCharsets.UTF_8));
        return root.resolve(encoded).resolve("revisions").resolve(revision + ".bin");
    }
}

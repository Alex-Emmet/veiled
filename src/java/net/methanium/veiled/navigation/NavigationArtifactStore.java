package net.methanium.veiled.navigation;

import java.nio.file.*;
import java.io.IOException;
import java.util.Base64;
import java.nio.charset.StandardCharsets;

public final class NavigationArtifactStore {
    private final Path root;
    public NavigationArtifactStore(Path root) { this.root = root; }
    public boolean exists(String template, long revision) { return Files.isRegularFile(path(template, revision)); }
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
        try { Files.deleteIfExists(path(template, revision)); }
        catch (IOException failure) { throw new IllegalStateException("Could not delete navigation", failure); }
    }
    private Path path(String template, long revision) {
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(template.getBytes(StandardCharsets.UTF_8));
        return root.resolve(encoded).resolve("revisions").resolve(revision + ".bin");
    }
}

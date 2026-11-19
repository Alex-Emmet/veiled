package net.methanium.veiled.client.navigation;

import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;

/** Artifact-worker-owned cache. Only complete, checked artifacts get a final filename. */
final class ClientNavigationCache {
    private final Path directory;
    private final LinkedHashMap<String, PreparedNavigationGraph> graphs = new LinkedHashMap<>(4, .75f, true);
    private long retainedBytes;
    ClientNavigationCache(Path directory) { this.directory = directory; }
    PreparedNavigationGraph load(String hash) throws IOException {
        var cached = graphs.get(hash);
        if (cached != null) return cached;
        Path path = path(hash);
        if (!Files.isRegularFile(path)) return null;
        try {
            if (Files.size(path) > NavigationArtifactCodec.MAX_BYTES) throw new IOException("Cached graph is too large");
            byte[] bytes = Files.readAllBytes(path);
            var graph = validate(hash, bytes);
            retain(hash, graph);
            return graph;
        } catch (IOException failure) { Files.deleteIfExists(path); return null; }
    }
    PreparedNavigationGraph store(String hash, byte[] bytes) throws IOException {
        var graph = validate(hash, bytes);
        Files.createDirectories(directory);
        Path finalPath = path(hash), staging = directory.resolve(hash + ".tmp");
        try {
            Files.write(staging, bytes);
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.replace(staging, finalPath);
        } finally { Files.deleteIfExists(staging); }
        try (var files = Files.list(directory)) {
            var entries = files.filter(path -> path.getFileName().toString().matches("[0-9a-f]{64}\\.bin"))
                .sorted(Comparator.comparingLong((Path path) -> path.toFile().lastModified()).reversed()).toList();
            for (int i = 4; i < entries.size(); i++) Files.deleteIfExists(entries.get(i));
        }
        retain(hash, graph);
        return graph;
    }
    private PreparedNavigationGraph validate(String hash, byte[] bytes) throws IOException {
        if (!NavigationArtifactCodec.hash(bytes).equals(hash)) throw new IOException("Navigation content hash mismatch");
        return PreparedNavigationGraph.build(NavigationArtifactCodec.decode(bytes));
    }
    private void retain(String hash, PreparedNavigationGraph graph) {
        long bytes = estimate(graph);
        if (bytes > 64L * 1024 * 1024 || graphs.containsKey(hash)) return;
        graphs.put(hash, graph); retainedBytes += bytes;
        while (graphs.size() > 4 || retainedBytes > 64L * 1024 * 1024) {
            var oldest = graphs.entrySet().iterator(); retainedBytes -= estimate(oldest.next().getValue()); oldest.remove();
        }
    }
    private long estimate(PreparedNavigationGraph prepared) {
        var graph = prepared.graph();
        return graph.nodes().size() * 256L + graph.adjacency().stream().mapToLong(List::size).sum() * 512L
            + Integer.BYTES * ((long) prepared.reverseIndex().offsets().length + prepared.reverseIndex().predecessors().length);
    }
    private Path path(String hash) {
        if (!hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid graph hash");
        return directory.resolve(hash + ".bin");
    }
}

package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.LoadedNavigationArtifact;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAdmission;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

final class ClientNavigationCache implements AutoCloseable {
    private static final long MAX_RETAINED_BYTES = 64L << 20;
    private static final long MAX_RETAINED_UNITS = 1_000_000;
    private final Path directory;
    private final NavigationAdmission admission;
    private final LinkedHashMap<String, LoadedNavigationArtifact> graphs = new LinkedHashMap<>(4, .75f, true);
    private long retainedBytes, retainedUnits;
    private boolean closed;

    ClientNavigationCache(Path directory) {
        this(directory, NavigationAdmission.CLIENT);
    }

    ClientNavigationCache(Path directory, NavigationAdmission admission) {
        this.directory = directory;
        this.admission = admission;
    }

    LoadedNavigationArtifact load(String hash) throws IOException {
        synchronized (this) {
            if (closed) return null;
            var cached = graphs.get(hash);
            if (cached != null) return cached.retain();
        }

        Path path = path(hash);
        try {
            var graph = validate(hash, NavigationBytes.read(path, admission, this::evictOptional));
            retain(hash, graph);
            return graph;
        } catch (NoSuchFileException missing) {
            return null;
        } catch (InvalidNavigationArtifactException failure) {
            Files.deleteIfExists(path);
            return null;
        }
    }

    LoadedNavigationArtifact store(String hash, NavigationBytes bytes) throws IOException {
        var graph = validate(hash, bytes);
        boolean delivered = false;
        try {
            Files.createDirectories(directory);
            Path finalPath = path(hash), staging = directory.resolve(hash + ".tmp");
            try {
                graph.write(staging);
                DurableFiles.replace(staging, finalPath);
            } finally {
                Files.deleteIfExists(staging);
            }
            try (var files = Files.list(directory)) {
                var entries = files.filter(path -> path.getFileName().toString().matches("[0-9a-f]{64}\\.bin"))
                    .sorted(Comparator.comparingLong((Path path) -> path.toFile().lastModified()).reversed()).toList();
                for (int i = 4; i < entries.size(); i++) Files.deleteIfExists(entries.get(i));
            }
            retain(hash, graph);
            delivered = true;
            return graph;
        } finally {
            if (!delivered) graph.close();
        }
    }

    private LoadedNavigationArtifact validate(String hash, NavigationBytes bytes) throws IOException {
        try (bytes) {
            if (!bytes.hash().equals(hash)) throw new InvalidNavigationArtifactException("Navigation content hash mismatch");
            synchronized (this) {
                var cached = graphs.get(hash);
                if (cached != null) return cached.retain();
            }
            return NavigationArtifactCodec.decode(bytes, true, admission, NavigationArtifactCodec.DEFAULT_POLICY, this::evictOptional);
        }
    }

    private synchronized void retain(String hash, LoadedNavigationArtifact graph) {
        long units = graph.retainedUnits();
        if (closed || graph.length() > MAX_RETAINED_BYTES || units > MAX_RETAINED_UNITS || graphs.containsKey(hash)) return;
        graphs.put(hash, graph.retain());
        retainedBytes += graph.length();
        retainedUnits += units;

        while (graphs.size() > 4 || retainedBytes > MAX_RETAINED_BYTES || retainedUnits > MAX_RETAINED_UNITS) {
            var oldest = graphs.pollFirstEntry().getValue();
            retainedBytes -= oldest.length();
            retainedUnits -= oldest.retainedUnits();
            oldest.close();
        }
    }

    synchronized void evictOptional() {
        var iterator = graphs.values().iterator();
        while (iterator.hasNext()) {
            var graph = iterator.next();
            if (!graph.exclusivelyOwned()) continue;
            retainedBytes -= graph.length();
            retainedUnits -= graph.retainedUnits();
            iterator.remove();
            graph.close();
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        graphs.values().forEach(LoadedNavigationArtifact::close);
        graphs.clear();
        retainedBytes = 0;
        retainedUnits = 0;
    }

    private Path path(String hash) {
        if (!hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid graph hash");
        return directory.resolve(hash + ".bin");
    }
}

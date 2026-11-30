package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.LoadedNavigationArtifact;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

final class ClientNavigationCache implements AutoCloseable {
    private static final long MAX_RETAINED_BYTES = 64L << 20;
    private static final long MAX_RETAINED_UNITS = 1_000_000;
    private final Path directory;
    private final NavigationAccounting accounting;
    private final LinkedHashMap<String, LoadedNavigationArtifact> graphs = new LinkedHashMap<>(4, .75f, true);
    private long retainedBytes, retainedUnits;
    private boolean closed;

    ClientNavigationCache(Path directory, NavigationAccounting accounting) {
        this.directory = directory;
        this.accounting = accounting;
    }

    LoadedNavigationArtifact load(String hash) throws IOException {
        return load(hash, new IoCancellation());
    }

    LoadedNavigationArtifact load(String hash, IoCancellation cancellation) throws IOException {
        cancellation.check();
        synchronized (this) {
            if (closed) return null;
            var cached = graphs.get(hash);
            if (cached != null) return cached.retain();
        }

        Path path = path(hash);
        try {
            var graph = validate(hash, NavigationBytes.read(path, accounting, cancellation::check), cancellation);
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
        return store(hash, bytes, new IoCancellation());
    }

    LoadedNavigationArtifact store(String hash, NavigationBytes bytes, IoCancellation cancellation) throws IOException {
        var graph = validate(hash, bytes, cancellation);
        boolean delivered = false;
        try {
            cancellation.check();
            Files.createDirectories(directory);
            Path finalPath = path(hash), staging = Files.createTempFile(directory, hash + "-", ".tmp");
            try {
                graph.write(staging, cancellation::check);
                cancellation.check();
                DurableFiles.replace(staging, finalPath);
            } finally {
                Files.deleteIfExists(staging);
            }
            cancellation.check();
            trim(cancellation);
            retain(hash, graph);
            delivered = true;
            return graph;
        } finally {
            if (!delivered) graph.close();
        }
    }

    PagedNavigationFile loadPaged(String hash, byte[] header, long length, IoCancellation cancellation) throws IOException {
        var path = path(hash);
        try {
            return openVerifiedPaged(path, hash, header, length, cancellation);
        } catch (NoSuchFileException missing) {
            return null;
        } catch (InvalidNavigationArtifactException invalid) {
            Files.deleteIfExists(path);
            return null;
        }
    }

    PagedNavigationFile reopenPaged(String hash, byte[] header, long length, IoCancellation cancellation) throws IOException {
        cancellation.check();
        try {
            return openVerifiedPaged(path(hash), hash, header, length, cancellation);
        } catch (NoSuchFileException missing) {
            return null;
        }
    }

    Path createPagedStaging() throws IOException {
        Files.createDirectories(directory);
        return Files.createTempFile(directory, "navigation-", ".tmp");
    }

    PagedNavigationFile installPaged(Path staging, String hash, byte[] header, long length, IoCancellation cancellation)
            throws IOException {
        try (var checked = openVerifiedPaged(staging, hash, header, length, cancellation)) {
            cancellation.check();
        }

        var target = path(hash);
        DurableFiles.replace(staging, target);
        trim(cancellation);
        return PagedNavigationFile.open(target, cancellation::check);
    }

    private static PagedNavigationFile openVerifiedPaged(Path path, String hash, byte[] header, long length,
            IoCancellation cancellation) throws IOException {
        var channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        boolean retained = false;
        try {
            if (channel.size() != length) throw new InvalidNavigationArtifactException("Navigation cache length mismatch");
            var content = PackageHashes.inspect(Channels.newInputStream(channel), cancellation::check);
            if (!content.sha256().equals(hash)) throw new InvalidNavigationArtifactException("Navigation cache hash mismatch");
            var file = PagedNavigationFile.open(channel, cancellation::check);
            if (!Arrays.equals(file.header(), header))
                throw new InvalidNavigationArtifactException("Navigation root differs from advertised manifest");
            retained = true;
            return file;
        } finally {
            if (!retained) channel.close();
        }
    }

    private void trim(IoCancellation cancellation) throws IOException {
        try (var files = Files.list(directory)) {
            var entries = files.filter(path -> path.getFileName().toString().matches("[0-9a-f]{64}\\.bin"))
                .sorted(Comparator.comparingLong((Path path) -> path.toFile().lastModified()).reversed()).toList();
            for (int i = 4; i < entries.size(); i++) {
                cancellation.check();
                Files.deleteIfExists(entries.get(i));
            }
        }
    }

    private LoadedNavigationArtifact validate(String hash, NavigationBytes bytes, IoCancellation cancellation) throws IOException {
        try (bytes) {
            if (!bytes.hash(cancellation::check).equals(hash)) throw new InvalidNavigationArtifactException("Navigation content hash mismatch");
            synchronized (this) {
                var cached = graphs.get(hash);
                if (cached != null) return cached.retain();
            }
            return NavigationArtifactCodec.decode(bytes, true, accounting, NavigationArtifactCodec.DEFAULT_POLICY, cancellation::check);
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

package net.methanium.veiled.client.navigation;

import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.LoadedNavigationArtifact;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCapacityException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationSourceDisposal;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

final class ClientNavigationCache implements AutoCloseable {
    private static final long MAX_RETAINED_BYTES = 64L << 20;
    static final long LEGACY_ENCODED_BUDGET = MAX_RETAINED_BYTES + NavigationArtifactCodec.MAX_BYTES;
    private static final long MAX_RETAINED_UNITS = 1_000_000;
    private static final long LEGACY_DISK_BUDGET = 4L * NavigationArtifactCodec.MAX_BYTES;
    private final Path directory;
    private final NavigationAccounting accounting;
    private final Budget diskBudget;
    private final LinkedHashMap<String, LoadedNavigationArtifact> graphs = new LinkedHashMap<>(4, .75f, true);
    private long retainedBytes, retainedUnits;
    private boolean closed;
    private ClientNavigationDisk disk;
    private boolean recovered;

    @FunctionalInterface
    interface Budget { long bytes() throws IOException; }

    ClientNavigationCache(Path directory, NavigationAccounting accounting) {
        this(directory, accounting, () -> 0);
    }

    ClientNavigationCache(Path directory, NavigationAccounting accounting, Budget diskBudget) {
        this.directory = directory;
        this.accounting = accounting;
        this.diskBudget = diskBudget;
    }

    private synchronized ClientNavigationDisk disk(IoCancellation cancellation) throws IOException {
        if (closed) throw new IOException("Navigation cache retired");
        if (disk == null) disk = new ClientNavigationDisk(directory);
        if (!recovered) {
            disk.recover(cancellation);
            recovered = true;
        }
        return disk;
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

        var storage = disk(cancellation);
        var graph = readEntry(storage, hash, cancellation, true,
            entry -> validate(hash, NavigationBytes.read(entry.file, accounting, cancellation::check, LEGACY_ENCODED_BUDGET), cancellation));
        if (graph != null) retain(hash, graph);
        return graph;
    }

    LoadedNavigationArtifact store(String hash, NavigationBytes bytes) throws IOException {
        return store(hash, bytes, new IoCancellation());
    }

    LoadedNavigationArtifact store(String hash, NavigationBytes bytes, IoCancellation cancellation) throws IOException {
        var graph = validate(hash, bytes, cancellation);
        boolean delivered = false;
        try {
            cancellation.check();
            var storage = disk(cancellation);
            long budget = diskBudget.bytes();
            var stage = storage.reserve(graph.length(), budget == 0 ? LEGACY_DISK_BUDGET : budget, cancellation);
            if (stage != null) {
                try {
                    graph.write(stage.data(), cancellation::check);
                    storage.replace(stage, hash, cancellation, false);
                } finally {
                    closeOrRetain(storage, "Legacy navigation staging", stage);
                }
            }
            cancellation.check();
            retain(hash, graph);
            delivered = true;
            return graph;
        } finally {
            if (!delivered) graph.close();
        }
    }

    ClientNavigationReader loadPaged(String hash, byte[] header, long length, IoCancellation cancellation) throws IOException {
        return readPaged(hash, header, length, cancellation, true);
    }

    ClientNavigationReader reopenPaged(String hash, byte[] header, long length, IoCancellation cancellation) throws IOException {
        return readPaged(hash, header, length, cancellation, false);
    }

    private ClientNavigationReader readPaged(String hash, byte[] header, long length, IoCancellation cancellation,
            boolean discardInvalid) throws IOException {
        var storage = disk(cancellation);
        try {
            return readEntry(storage, hash, cancellation, discardInvalid,
                entry -> entry.reader(openVerifiedPaged(entry.file, hash, header, length, cancellation)));
        } catch (NavigationCapacityException capacity) {
            if (capacity.reason() == NavigationCapacityException.Reason.BUSY) return null;
            throw capacity;
        }
    }

    ClientNavigationDisk.Stage createPagedStaging(long length, IoCancellation cancellation) throws IOException {
        return disk(cancellation).reserve(length, diskBudget.bytes(), cancellation);
    }

    ClientNavigationReader installPaged(ClientNavigationDisk.Stage stage, String hash, byte[] header, long length,
            IoCancellation cancellation)
            throws IOException {
        var storage = disk(cancellation);
        var staged = new PinnedEntry(null);
        try {
            staged.open(stage.data());
            openVerifiedPaged(staged.file, hash, header, length, cancellation);
            cancellation.check();
        } finally {
            closeOrRetain(storage, "Staged navigation file", staged);
        }

        var existing = loadPaged(hash, header, length, cancellation);
        if (existing != null) return existing;
        var pin = storage.replace(stage, hash, cancellation, true);
        if (pin == null) {
            existing = loadPaged(hash, header, length, cancellation);
            if (existing != null) return existing;
            throw new IOException("Navigation cache entry is busy");
        }
        var promoted = new PinnedEntry(pin);
        try {
            promoted.open(storage.path(hash));
            return promoted.reader(PagedNavigationFile.open(promoted.file, cancellation::check));
        } catch (IOException | RuntimeException | Error failure) {
            closeOrRetain(storage, "Promoted navigation entry", promoted);
            throw failure;
        }
    }

    @FunctionalInterface
    private interface EntryRead<T> { T read(PinnedEntry entry) throws IOException; }

    private static final class PinnedEntry implements Closeable {
        private final Closeable pin;
        private FileChannel file;
        private NavigationSourceDisposal disposal;
        private boolean transferred;

        PinnedEntry(Closeable pin) { this.pin = pin; }

        void open(Path path) throws IOException {
            file = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        }

        ClientNavigationReader reader(PagedNavigationFile file) {
            var reader = new ClientNavigationReader(file, this);
            transferred = true;
            return reader;
        }

        @Override public void close() throws IOException {
            if (disposal == null) disposal = new NavigationSourceDisposal(file, pin);
            disposal.close();
        }
    }

    private <T> T readEntry(ClientNavigationDisk storage, String hash, IoCancellation cancellation, boolean discardInvalid,
            EntryRead<T> read) throws IOException {
        cancellation.check();
        var path = storage.path(hash);
        var pin = storage.pin(hash);

        BasicFileAttributes invalid;
        var entry = new PinnedEntry(pin);
        try {
            var identity = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!identity.isRegularFile()) throw new IOException("Invalid navigation cache file " + path);
            entry.open(path);
            try {
                return read.read(entry);
            } catch (InvalidNavigationArtifactException failure) {
                if (!discardInvalid) throw failure;
                invalid = identity;
            }
        } catch (NoSuchFileException missing) {
            return null;
        } finally {
            if (!entry.transferred) closeOrRetain(storage, "Navigation cache entry", entry);
        }
        storage.removeIfUnchanged(hash, invalid);
        return null;
    }

    private static void closeOrRetain(ClientNavigationDisk storage, String resource, Closeable owned) {
        try { owned.close(); }
        catch (IOException failure) { storage.retainCleanup(resource, owned); }
    }

    private static PagedNavigationFile openVerifiedPaged(FileChannel channel, String hash, byte[] header, long length,
            IoCancellation cancellation) throws IOException {
        var content = PackageHashes.inspect(Channels.newInputStream(channel), cancellation::check);
        if (!content.sha256().equals(hash)) throw new InvalidNavigationArtifactException("Navigation cache hash mismatch");
        if (channel.size() != length) throw new IOException("Navigation cache length differs from advertised manifest");
        var file = PagedNavigationFile.open(channel, cancellation::check);
        if (!Arrays.equals(file.header(), header))
            throw new IOException("Navigation root differs from advertised manifest");
        return file;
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
    public synchronized void close() throws IOException {
        closed = true;
        graphs.values().forEach(LoadedNavigationArtifact::close);
        graphs.clear();
        retainedBytes = 0;
        retainedUnits = 0;
        if (disk != null) disk.close();
    }

    CompletableFuture<Void> retire() {
        CompletableFuture<Void> readers;
        synchronized (this) {
            closed = true;
            readers = disk == null ? CompletableFuture.completedFuture(null) : disk.settled();
        }
        return readers.thenCompose(ignored -> new ClientNavigationRetirement.CleanupReceipt("Navigation cache",
            executor -> CompletableFuture.runAsync(() -> {
                try { close(); }
                catch (IOException failure) { throw new java.util.concurrent.CompletionException(failure); }
            }, executor)).start());
    }
}

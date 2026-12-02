package net.methanium.veiled.hosting.catalogue.archive;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.io.BufferedOutputStream;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Coordinates package writes to the same filesystem within this process. */
public final class PackageScratch implements AutoCloseable {
    private static final long GROWTH_BYTES = 4L * 1024 * 1024;
    private static final Map<Object, Long> PROMISED = new HashMap<>();

    private final FileStore store;
    private final Object filesystem;
    private final boolean grow;
    private long remaining;
    private boolean closed;

    public static PackageScratch reserve(Path directory, long bytes) throws IOException {
        var store = Files.getFileStore(directory);
        return new PackageScratch(store, filesystem(directory, store), bytes, false);
    }

    public static PackageScratch track(Path directory) throws IOException {
        var store = Files.getFileStore(directory);
        return new PackageScratch(store, filesystem(directory, store), 0, true);
    }

    PackageScratch(FileStore store, Object filesystem, long bytes, boolean grow) throws IOException {
        this.store = store;
        this.filesystem = filesystem;
        this.grow = grow;
        if (bytes < 0 || bytes > Long.MAX_VALUE - StorageBudget.RESERVE_BYTES)
            throw new IllegalArgumentException("Invalid package scratch reservation");
        synchronized (PROMISED) {
            long available = available();
            StorageBudget.require(available, bytes);
            add(bytes);
        }
    }

    private static Object filesystem(Path path, FileStore store) throws IOException {
        return path.getFileSystem().supportedFileAttributeViews().contains("unix")
            ? Files.getAttribute(path, "unix:dev") : store == null ? Files.getFileStore(path) : store;
    }

    private long available() throws IOException {
        long usable = Math.max(0, store.getUsableSpace() - StorageBudget.RESERVE_BYTES);
        return Math.max(0, usable - PROMISED.getOrDefault(filesystem, 0L));
    }

    private void add(long bytes) {
        if (bytes == 0) return;
        PROMISED.merge(filesystem, bytes, Math::addExact);
        remaining += bytes;
    }

    public void requireRemaining(long bytes) throws IOException {
        if (bytes < 0) throw new IllegalArgumentException("Negative package scratch write");
        synchronized (PROMISED) {
            if (closed) throw new IllegalStateException("Package scratch reservation is closed");
            if (bytes <= remaining) return;
            long needed = bytes - remaining;
            if (!grow) throw new StorageBudget.InsufficientStorageException();
            long available = available();
            StorageBudget.require(available, needed);
            add(Math.min(available, Math.max(needed, GROWTH_BYTES)));
        }
    }

    private void consume(long bytes) {
        long outstanding = PROMISED.getOrDefault(filesystem, 0L) - bytes;
        if (outstanding == 0) PROMISED.remove(filesystem);
        else PROMISED.put(filesystem, outstanding);
        remaining -= bytes;
    }

    public OutputStream open(Path target, OpenOption... options) throws IOException {
        return open(target, Long.MAX_VALUE, options);
    }

    public OutputStream open(Path target, long limit, OpenOption... options) throws IOException {
        Path directory = target.toAbsolutePath().getParent();
        if (!filesystem.equals(filesystem(directory, null)))
            throw new IOException("Package output is on a different filesystem from its scratch reservation");
        if (options.length == 0) options = new OpenOption[]{StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE};
        return meter(Files.newOutputStream(target, options), limit);
    }

    public void copy(Path source, Path target, PackageHashes.Checkpoint checkpoint, OpenOption... options) throws IOException {
        copy(source, target, Long.MAX_VALUE, checkpoint, options);
    }

    public void copy(Path source, Path target, long limit, PackageHashes.Checkpoint checkpoint, OpenOption... options)
            throws IOException {
        try (var input = Files.newInputStream(source); var output = open(target, limit, options)) {
            PackageHashes.copy(input, output, checkpoint);
        }
    }

    public void write(Path target, byte[] bytes, OpenOption... options) throws IOException {
        try (var output = open(target, options)) {
            output.write(bytes);
        }
    }

    OutputStream meter(OutputStream output, long limit) {
        return new OutputStream() {
            private final byte[] single = new byte[1];
            private long unwritten = limit;

            @Override public void write(int value) throws IOException {
                single[0] = (byte) value;
                write(single, 0, 1);
            }

            @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                Objects.checkFromIndexSize(offset, length, bytes.length);
                if (length > unwritten) throw new IOException("Package output exceeds its byte limit");
                writeReserved(output, bytes, offset, length);
                unwritten -= length;
            }

            @Override public void flush() throws IOException { output.flush(); }
            @Override public void close() throws IOException { output.close(); }
        };
    }

    private synchronized void writeReserved(OutputStream output, byte[] bytes, int offset, int length) throws IOException {
        requireRemaining(length);
        output.write(bytes, offset, length);
        wrote(length);
    }

    public void wrote(long bytes) {
        synchronized (PROMISED) {
            if (closed || bytes < 0 || bytes > remaining) throw new IllegalStateException("Invalid package scratch accounting");
            consume(bytes);
        }
    }

    public long blockSize() throws IOException {
        try {
            return store.getBlockSize();
        } catch (UnsupportedOperationException unsupported) {
            return 1;
        }
    }

    public synchronized void writeSparse(FileChannel file, ByteBuffer bytes, long offset, long blockBytes) throws IOException {
        requireRemaining(blockBytes);
        while (bytes.hasRemaining()) offset += file.write(bytes, offset);
        wrote(blockBytes);
    }

    @Override public synchronized void close() {
        synchronized (PROMISED) {
            if (closed) return;
            closed = true;
            consume(remaining);
        }
    }
}

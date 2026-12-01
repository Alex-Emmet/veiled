package net.methanium.veiled.network.codec.cartography;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.lang.ref.Cleaner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class CartographyFrameStore implements AutoCloseable {
    private static final Cleaner CLEANER = Cleaner.create();
    private static final int DECODED_BYTES = 512 * 1024;

    private static final class FileHandle implements Runnable {
        private final Path path;
        private final RandomAccessFile file;
        private boolean fileClosed;
        private boolean deleted;

        FileHandle(Path path, RandomAccessFile file) {
            this.path = path;
            this.file = file;
        }

        synchronized void close() throws IOException {
            if (!fileClosed) {
                file.close();
                fileClosed = true;
            }
            if (path != null && !deleted) {
                Files.deleteIfExists(path);
                deleted = true;
            }
        }

        @Override
        public void run() {
            try {
                close();
            } catch (IOException failure) {
                System.getLogger(CartographyFrameStore.class.getName())
                    .log(System.Logger.Level.WARNING, "Could not remove cartography spool", failure);
            }
        }
    }

    private record Frame(List<?> rows, int cost) {}

    private final RandomAccessFile file;
    private final CartographyArchive.Source remote;
    private final long remoteLength;
    private final FileHandle handle;
    private final Cleaner.Cleanable cleanup;
    private final LinkedHashMap<Long, Frame> cache = new LinkedHashMap<>(16, 0.75f, true);
    private int decodedBytes;
    private boolean closed;
    private boolean disposed;

    CartographyFrameStore(Path path) throws IOException {
        file = new RandomAccessFile(path.toFile(), "r");
        remote = null;
        remoteLength = 0;
        handle = new FileHandle(null, file);
        cleanup = CLEANER.register(this, handle);
    }

    public CartographyFrameStore() throws IOException {
        remote = null;
        remoteLength = 0;
        Path path = Files.createTempFile("veiled-cartography-", ".frames");
        try {
            file = new RandomAccessFile(path.toFile(), "rw");
        } catch (IOException failure) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
        // Unlink on systems that allow it so a stopped process leaves no spool behind.
        try {
            Files.delete(path);
            path = null;
        } catch (IOException ignored) {
            // Systems that keep the name while open remove it during cleanup.
        }
        handle = new FileHandle(path, file);
        cleanup = CLEANER.register(this, handle);
    }

    CartographyFrameStore(long length, CartographyArchive.Source source) {
        file = null;
        remote = source;
        remoteLength = length;
        handle = null;
        cleanup = null;
    }

    synchronized void write(long offset, byte[] bytes) throws IOException {
        file.seek(offset);
        file.write(bytes);
    }

    public synchronized long append(byte[] bytes) throws IOException {
        long offset = file.length();
        write(offset, bytes);
        return offset;
    }

    synchronized long length() throws IOException {
        return remote == null ? file.length() : remoteLength;
    }

    void read(long offset, byte[] bytes, int start, int length) throws IOException {
        if (remote != null) {
            if (offset < 0 || length > remoteLength - offset) throw new EOFException();
            remote.read(offset, bytes, start, length);
            return;
        }
        synchronized (this) {
            file.seek(offset);
            file.readFully(bytes, start, length);
        }
    }

    public byte[] read(long offset, int length) throws IOException {
        byte[] bytes = new byte[length];
        read(offset, bytes, 0, length);
        return bytes;
    }

    OutputStream output() {
        return new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                synchronized (CartographyFrameStore.this) {
                    file.write(value);
                }
            }

            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                synchronized (CartographyFrameStore.this) {
                    file.write(bytes, offset, length);
                }
            }
        };
    }

    InputStream input(long start, long end) {
        return new InputStream() {
            private long position = start;

            @Override
            public int read() throws IOException {
                if (position == end) return -1;
                synchronized (CartographyFrameStore.this) {
                    file.seek(position);
                    int value = file.read();
                    if (value == -1) throw new EOFException();
                    position++;
                    return value;
                }
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                Objects.checkFromIndexSize(offset, length, bytes.length);
                if (length == 0) return 0;
                if (position == end) return -1;
                int count = (int) Math.min(length, end - position);
                CartographyFrameStore.this.read(position, bytes, offset, count);
                position += count;
                return count;
            }
        };
    }

    @SuppressWarnings("unchecked")
    public <T> List<T> cached(long frame, int cost, Supplier<List<T>> load) {
        Frame prior;
        synchronized (this) {
            prior = cache.get(frame);
        }
        if (prior != null) return (List<T>) prior.rows();

        List<T> rows = load.get();
        synchronized (this) {
            var cached = cache.get(frame);
            if (cached != null) return (List<T>) cached.rows();
            if (closed || cost > DECODED_BYTES) return rows;
            while (decodedBytes + cost > DECODED_BYTES) decodedBytes -= cache.pollFirstEntry().getValue().cost();
            cache.put(frame, new Frame(rows, cost));
            decodedBytes += cost;
            return rows;
        }
    }

    @FunctionalInterface
    interface RowReader<T> {
        T read() throws IOException;
    }

    <T> T cachedRow(long frame, int cost, RowReader<T> read) {
        return cached(frame, cost, () -> {
            try {
                return List.of(read.read());
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }).getFirst();
    }

    synchronized void evictDecoded() {
        cache.clear();
        decodedBytes = 0;
    }

    @Override
    public synchronized void close() {
        if (disposed) return;
        if (!closed) {
            closed = true;
            evictDecoded();
        }
        if (remote != null) {
            remote.close();
        } else {
            try {
                handle.close();
            } catch (IOException failure) {
                throw new UncheckedIOException("Could not dispose cartography spool", failure);
            }
            cleanup.clean();
        }
        disposed = true;
    }
}

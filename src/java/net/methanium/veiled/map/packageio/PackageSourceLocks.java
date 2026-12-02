package net.methanium.veiled.map.packageio;

import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

final class PackageSourceLocks {
    private static final Map<Path, Pin> PINS = new HashMap<>();

    private static final class Pin {
        final FileChannel channel;
        final FileLock lock;
        final boolean shared;
        int users = 1;
        boolean lockReleased;
        boolean cleanupRetained;

        Pin(FileChannel channel, FileLock lock, boolean shared) {
            this.channel = channel;
            this.lock = lock;
            this.shared = shared;
        }

        void release() throws IOException {
            if (!lockReleased) {
                lock.release();
                lockReleased = true;
            }
            channel.close();
        }
    }

    private PackageSourceLocks() {}

    static synchronized Closeable acquire(Path file) throws IOException {
        var key = file.toAbsolutePath().normalize();
        var pin = PINS.get(key);
        if (pin != null) {
            if (pin.users == 0) throw new PackageInUseException();
            if (!pin.shared) throw new OverlappingFileLockException();
            pin.users++;
        } else {
            pin = openPin(key, true);
        }
        return lease(key, pin);
    }

    static synchronized Closeable exclusive(Path file) throws IOException {
        var key = file.toAbsolutePath().normalize();
        if (PINS.containsKey(key)) throw new PackageInUseException();
        return lease(key, openPin(key, false));
    }

    private static Closeable lease(Path key, Pin retained) {
        return new Closeable() {
            private boolean closed;

            @Override public void close() throws IOException {
                synchronized (PackageSourceLocks.class) {
                    if (!closed) {
                        closed = true;
                        retained.users--;
                    }
                    if (retained.users == 0 && PINS.get(key) == retained) {
                        try {
                            retained.release();
                        } catch (IOException failure) {
                            if (!retained.cleanupRetained) {
                                retained.cleanupRetained = true;
                                retire(this);
                            }
                            throw failure;
                        }
                        PINS.remove(key);
                    }
                }
            }
        };
    }

    private static Pin openPin(Path key, boolean shared) throws IOException {
        Files.createDirectories(key.getParent());
        var channel = FileChannel.open(key, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
        try {
            var lock = channel.tryLock(0, Long.MAX_VALUE, shared);
            if (lock == null) throw new PackageInUseException();
            var pin = new Pin(channel, lock, shared);
            PINS.put(key, pin);
            return pin;
        } catch (OverlappingFileLockException busy) {
            retire(channel);
            throw new PackageInUseException();
        } catch (IOException | RuntimeException | Error failure) {
            retire(channel);
            throw failure;
        }
    }

    static void retire(AutoCloseable resource) {
        DetachedStorageDrain.releaseAfterRetrying("Installed package source", CompletableFuture.completedFuture(null), resource);
    }
}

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
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

final class PackageSourceLocks {
    private static final Map<Path, Pin> PINS = new HashMap<>();

    @FunctionalInterface
    interface ChannelCloser {
        void close(FileChannel channel) throws IOException;
    }

    private static final class Pin {
        final FileLock lock;
        final boolean shared;
        final ChannelCloser closer;
        int users = 1;
        final CompletableFuture<Void> released = new CompletableFuture<>();

        Pin(FileLock lock, boolean shared, ChannelCloser closer) {
            this.lock = lock;
            this.shared = shared;
            this.closer = closer;
        }
    }

    private PackageSourceLocks() {}

    static Lease acquire(Path file) throws IOException {
        return acquire(file, FileChannel::close);
    }

    static synchronized Lease acquire(Path file, ChannelCloser closer) throws IOException {
        var key = lockKey(file);
        var pin = PINS.get(key);
        if (pin != null) {
            if (pin.users == 0) throw new PackageInUseException();
            if (!pin.shared) throw new OverlappingFileLockException();
            pin.users++;
        } else {
            pin = openPin(key, true, closer);
        }
        return new Lease(key, pin);
    }

    static synchronized Lease exclusive(Path file) throws IOException {
        var key = lockKey(file);
        if (PINS.containsKey(key)) throw new PackageInUseException();
        return new Lease(key, openPin(key, false, FileChannel::close));
    }

    static final class Lease implements Closeable {
        private final Path key;
        private final Pin pin;
        private CompletableFuture<Void> release;

        private Lease(Path key, Pin pin) {
            this.key = key;
            this.pin = pin;
        }

        CompletableFuture<Void> requestRelease() {
            synchronized (PackageSourceLocks.class) {
                if (release != null) return release.copy();
                if (--pin.users > 0) {
                    release = CompletableFuture.completedFuture(null);
                } else {
                    release = pin.released;
                    try {
                        // Closing the dedicated channel releases its file lock.
                        pin.closer.close(pin.lock.channel());
                        PINS.remove(key, pin);
                        release.complete(null);
                    } catch (IOException | RuntimeException failure) {
                        release.completeExceptionally(failure);
                    }
                }
                return release.copy();
            }
        }

        @Override public void close() throws IOException {
            ResourceCleanup.awaitIoRelease(requestRelease());
        }
    }

    static final class Ownership implements Closeable {
        private Lease lease;

        Ownership(Lease lease) {
            this.lease = lease;
        }

        Lease take() {
            var owned = lease;
            lease = null;
            return owned;
        }

        CompletableFuture<Void> retainCleanup(CompletableFuture<Void> backingReleased, Closeable... cleanup) {
            var owned = take();
            return DetachedStorageDrain.releaseAfterRetrying("package source " + owned.key, backingReleased, () -> {
                for (var step : cleanup) if (step != null) step.close();
                owned.close();
            }).settled();
        }

        @Override public void close() throws IOException {
            if (lease != null) take().close();
        }
    }

    private static Path lockKey(Path file) throws IOException {
        var path = file.toAbsolutePath().normalize();
        var parent = Files.createDirectories(path.getParent()).toRealPath();
        return parent.resolve(path.getFileName());
    }

    private static Pin openPin(Path key, boolean shared, ChannelCloser closer) throws IOException {
        var channel = FileChannel.open(key, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
        try {
            var lock = channel.tryLock(0, Long.MAX_VALUE, shared);
            if (lock == null) throw new PackageInUseException();
            var pin = new Pin(lock, shared, closer);
            PINS.put(key, pin);
            return pin;
        } catch (OverlappingFileLockException busy) {
            var failure = new PackageInUseException();
            ResourceCleanup.closeAfterFailure(channel, failure);
            throw failure;
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(channel, failure);
            throw failure;
        }
    }
}

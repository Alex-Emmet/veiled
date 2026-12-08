package net.methanium.veiled.relay;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

final class CatalogueFileLock implements AutoCloseable {
    static final class Busy extends IOException {
        Busy(String message) { super(message); }
        Busy(String message, Throwable cause) { super(message, cause); }
    }

    private static final Set<Path> OWNED = ConcurrentHashMap.newKeySet();
    private final Path path;
    private final FileChannel channel;
    private final FileLock lock;

    private CatalogueFileLock(Path path, FileChannel channel, FileLock lock) {
        this.path = path;
        this.channel = channel;
        this.lock = lock;
    }

    static CatalogueFileLock acquire(Path path, boolean wait, String busy) throws IOException {
        return acquire(canonical(path), wait, false, busy);
    }

    static CatalogueFileLock read(Path path, String busy) throws IOException {
        return acquire(canonical(path), false, true, busy);
    }

    static Path canonical(Path path) throws IOException {
        Path parent = path.getParent();
        if (!Files.isDirectory(parent)) Files.createDirectories(parent);
        return parent.toRealPath().resolve(path.getFileName());
    }

    static CatalogueFileLock acquire(Path canonical, boolean wait, boolean shared, String busy) throws IOException {
        // Closing another channel for the same file can release this process's lock.
        if (!OWNED.add(canonical)) throw new Busy(busy);
        FileChannel channel = null;
        try {
            channel = open(canonical, shared);
            FileLock lock = wait ? channel.lock(0, Long.MAX_VALUE, shared) : channel.tryLock(0, Long.MAX_VALUE, shared);
            if (lock == null) throw new Busy(busy);
            return new CatalogueFileLock(canonical, channel, lock);
        } catch (IOException | RuntimeException | Error failure) {
            if (channel != null) {
                try { channel.close(); }
                catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            }
            OWNED.remove(canonical);
            if (failure instanceof OverlappingFileLockException) throw new Busy(busy, failure);
            throw failure;
        }
    }

    private static FileChannel open(Path path, boolean shared) throws IOException {
        if (!shared) return FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try {
            return FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException missing) {
            try { Files.createFile(path); }
            catch (FileAlreadyExistsException createdByOtherProcess) { }
            return FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        }
    }

    @Override public synchronized void close() throws IOException {
        if (!channel.isOpen()) return;
        try (channel; lock) { }
        finally { OWNED.remove(path); }
    }
}

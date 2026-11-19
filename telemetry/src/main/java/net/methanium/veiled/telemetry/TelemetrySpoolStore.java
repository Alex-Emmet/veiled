package net.methanium.veiled.telemetry;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;

final class TelemetrySpoolStore implements AutoCloseable {
    interface DirectoryForce { void run() throws IOException; }
    private final Path directory;
    private final DirectoryForce directoryForce;
    private final Runnable closeFailure;
    private int items;
    private long bytes;
    private FileChannel lockChannel;
    private FileLock lock;
    private boolean directoryForceSupported = true;

    TelemetrySpoolStore(Path directory, DirectoryForce directoryForce, Runnable closeFailure) {
        this.directory = directory;
        this.directoryForce = directoryForce;
        this.closeFailure = closeFailure;
    }

    void open() throws IOException {
        Files.createDirectories(directory);
        if (Files.isSymbolicLink(directory)) throw new IOException("Symlink outbox");
        lockChannel = FileChannel.open(directory.resolve("owner.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try { lock = lockChannel.tryLock(); }
        catch (java.nio.channels.OverlappingFileLockException ignored) { }
    }

    boolean available() { return lock != null; }
    boolean directoryForceSupported() { return directoryForceSupported; }
    void disableDirectoryForce() { directoryForceSupported = false; }

    int items() { return items; }
    long bytes() { return bytes; }
    void retired(long size) {
        items = Math.max(0, items - 1);
        bytes = Math.max(0, bytes - size);
    }

    java.util.List<Path> entries(int limit) throws IOException {
        var oldest = new java.util.PriorityQueue<Path>(java.util.Comparator.reverseOrder());
        try (var stream = Files.newDirectoryStream(directory, "*.env")) {
            for (Path path : stream) {
                oldest.add(path);
                if (oldest.size() > limit) oldest.remove();
            }
        }
        var result = new java.util.ArrayList<>(oldest);
        result.sort(java.util.Comparator.naturalOrder());
        return result;
    }

    void refresh() throws IOException {
        int count = 0;
        long size = 0;
        try (var stream = Files.newDirectoryStream(directory, "*.env")) {
            for (var path : stream) {
                if (count < Integer.MAX_VALUE) count++;
                var attributes = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (attributes.isRegularFile()) size = attributes.size() > Long.MAX_VALUE - size ? Long.MAX_VALUE : size + attributes.size();
            }
        }
        items = count;
        bytes = size;
    }

    java.util.Properties readState() throws IOException {
        Path path = directory.resolve("state.properties");
        var state = new java.util.Properties();
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return state;
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 4096) throw new IOException("Invalid state");
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) { state.load(input); }
        return state;
    }

    void writeState(java.util.Properties state) throws IOException {
        var output = new java.io.ByteArrayOutputStream();
        state.store(output, null);
        writeAtomic(directory.resolve("state.properties"), output.toByteArray());
    }

    void writeAtomic(Path target, byte[] bytes) throws IOException {
        Path temporary = Files.createTempFile(directory, "pending-", ".tmp");
        try {
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                var buffer = ByteBuffer.wrap(bytes); while (buffer.hasRemaining()) channel.write(buffer); channel.force(true);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            try { forceDirectory(); } catch (IOException failure) { throw new PublishedButNotForced(failure); }
        } finally { Files.deleteIfExists(temporary); }
    }
    static final class PublishedButNotForced extends IOException {
        PublishedButNotForced(IOException cause) { super(cause); }
    }
    void forceDirectory() throws IOException {
        directoryForce.run();
        if (!directoryForceSupported) return;
        try (var channel = FileChannel.open(directory, StandardOpenOption.READ)) { channel.force(true); }
    }
    @Override public void close() {
        try { if (lock != null) lock.release(); } catch (IOException ignored) { closeFailure.run(); }
        try { if (lockChannel != null) lockChannel.close(); } catch (IOException ignored) { closeFailure.run(); }
        lock = null;
        lockChannel = null;
    }
}

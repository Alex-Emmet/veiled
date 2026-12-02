package net.methanium.veiled.telemetry;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Iterator;
import java.util.function.LongSupplier;

final class TelemetrySpoolStore implements AutoCloseable {
    interface DirectoryForce { void run() throws IOException; }
    private final Path directory;
    private final DirectoryForce directoryForce;
    private final Runnable closeFailure;
    private int items;
    private long bytes;
    private long physicalBytes;
    private boolean unfamiliar;
    private DirectoryStream<Path> accountingStream;
    private Iterator<Path> accountingIterator;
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
    void published(long size) {
        if (items < Integer.MAX_VALUE) items++;
        bytes = add(bytes, size);
        physicalBytes = add(physicalBytes, size);
    }

    void retired(long size) {
        items = Math.max(0, items - 1);
        bytes = Math.max(0, bytes - size);
        removedFile(size);
    }

    long physicalBytes() { return physicalBytes; }
    boolean unfamiliar() { return unfamiliar; }

    void removedFile(long size) {
        physicalBytes = Math.max(0, physicalBytes - size);
    }

    boolean account(DurableTransport.MaintenanceBudget budget, LongSupplier nanos) throws IOException {
        if (accountingIterator == null) {
            accountingStream = Files.newDirectoryStream(directory);
            accountingIterator = accountingStream.iterator();
            items = 0;
            bytes = 0;
            physicalBytes = 0;
            unfamiliar = false;
        }
        long start = nanos.getAsLong();
        for (int examined = 0; examined < budget.entries() && accountingIterator.hasNext(); examined++) {
            if (examined > 0 && nanos.getAsLong() - start >= budget.nanos()) break;
            Path path = accountingIterator.next();
            BasicFileAttributes attributes;
            try { attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS); }
            catch (NoSuchFileException missing) { continue; }
            if (!attributes.isRegularFile()) {
                unfamiliar = true;
                continue;
            }
            String name = path.getFileName().toString();
            if (name.endsWith(".env")) {
                published(attributes.size());
                try { unfamiliar |= SpoolNameCodec.decode(path) == null; }
                catch (IllegalArgumentException | ArithmeticException invalid) { unfamiliar = true; }
            } else {
                physicalBytes = add(physicalBytes, attributes.size());
                unfamiliar |= !name.equals("owner.lock") && !name.equals("state.properties")
                    && !name.equals("state.quarantine") && !isTemporary(path);
            }
        }
        if (accountingIterator.hasNext()) return false;
        closeAccounting();
        return true;
    }

    void closeAccounting() throws IOException {
        try { if (accountingStream != null) accountingStream.close(); }
        finally { accountingStream = null; accountingIterator = null; }
    }

    private static long add(long total, long size) {
        return size > Long.MAX_VALUE - total ? Long.MAX_VALUE : total + size;
    }

    static boolean isTemporary(Path path) {
        return path.getFileName().toString().matches("pending-[0-9]+\\.tmp");
    }

    void quarantineState() throws IOException {
        Path source = directory.resolve("state.properties");
        Path destination = directory.resolve("state.quarantine");
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Existing quarantined state requires operator recovery");
        Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
        forceDirectory();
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
        Path target = directory.resolve("state.properties");
        long previousSize;
        try {
            var attributes = Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            previousSize = attributes.isRegularFile() ? attributes.size() : 0;
        } catch (NoSuchFileException missing) { previousSize = 0; }
        try { writeAtomic(target, output.toByteArray()); }
        catch (PublishedButNotForced failure) {
            replacePhysicalSize(previousSize, output.size());
            throw failure;
        }
        replacePhysicalSize(previousSize, output.size());
    }

    private void replacePhysicalSize(long previousSize, long size) {
        removedFile(previousSize);
        physicalBytes = add(physicalBytes, size);
    }

    void writeAtomic(Path target, byte[] bytes) throws IOException {
        if (target.getFileName().toString().endsWith(".env") && Files.exists(target, LinkOption.NOFOLLOW_LINKS))
            throw new FileAlreadyExistsException(target.toString());
        Path temporary = Files.createTempFile(directory, "pending-", ".tmp");
        try {
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                var buffer = ByteBuffer.wrap(bytes); while (buffer.hasRemaining()) channel.write(buffer); channel.force(true);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            try { forceDirectory(); } catch (IOException failure) { throw new PublishedButNotForced(failure); }
        } finally {
            try { Files.deleteIfExists(temporary); }
            catch (IOException failure) {
                try { physicalBytes = add(physicalBytes, Files.size(temporary)); }
                catch (IOException attributesFailure) { failure.addSuppressed(attributesFailure); }
                throw failure;
            }
        }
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
        try { closeAccounting(); } catch (IOException ignored) { closeFailure.run(); }
        try { if (lock != null) lock.release(); } catch (IOException ignored) { closeFailure.run(); }
        try { if (lockChannel != null) lockChannel.close(); } catch (IOException ignored) { closeFailure.run(); }
        lock = null;
        lockChannel = null;
    }
}

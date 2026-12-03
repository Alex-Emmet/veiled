package net.methanium.veiled.client.navigation;

import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCapacityException;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

final class ClientNavigationDisk implements Closeable {
    private static final String HASH = "[0-9a-f]{64}";
    private static final String ID = "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    private static final String OWNER_LOCK = "owner.lock";
    private static final Object coordination = new Object();
    private static final Map<Path, LockHandle> owners = new HashMap<>();
    private static final Map<Path, EntryLock> entries = new HashMap<>();

    private final Path directory;
    private final Path staging;
    private final Path entryLocks;
    private final Path owner;
    private final OwnerCleanup cleanup;
    private final List<CompletableFuture<Void>> retiring = new ArrayList<>();
    private boolean closed;

    ClientNavigationDisk(Path directory) throws IOException {
        this.directory = directory.toAbsolutePath().normalize();
        staging = this.directory.resolve("staging/v1");
        entryLocks = this.directory.resolve("locks");
        owner = staging.resolve(UUID.randomUUID().toString());
        cleanup = new OwnerCleanup(owner);
        checkedDirectories(staging);
        checkedDirectories(entryLocks);
        coordinated(() -> {
            Files.createDirectory(owner);
            var handle = lock(owner.resolve(OWNER_LOCK), false, true);
            if (handle == null) throw new IOException("New navigation cache owner is locked");
            owners.put(owner, handle);
            return null;
        });
    }

    private static void checkedDirectories(Path directory) throws IOException {
        var current = directory.getRoot();
        for (var segment : directory) {
            current = current.resolve(segment);
            if (Files.notExists(current, LinkOption.NOFOLLOW_LINKS)) {
                try { Files.createDirectory(current); }
                catch (java.nio.file.FileAlreadyExistsException concurrentCreation) {}
            }
            if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Invalid navigation cache directory " + current);
            }
        }
    }

    void recover(IoCancellation cancellation) throws IOException {
        try (var candidates = Files.list(staging)) {
            var iterator = candidates.iterator();
            while (iterator.hasNext()) {
                cancellation.check();
                var candidate = iterator.next();
                if (candidate.equals(owner) || !candidate.getFileName().toString().matches(ID)) continue;
                try {
                    var cleanup = coordinated(() -> claimAbandoned(candidate));
                    if (cleanup != null) {
                        try { cleanup.close(); }
                        catch (IOException failure) { retainCleanup("Abandoned navigation staging", cleanup); }
                    }
                } catch (IOException failure) {
                    Veiled.LOGGER.warn("Navigation staging could not be claimed at {}", candidate, failure);
                }
            }
        }
    }

    private OwnerCleanup claimAbandoned(Path candidate) throws IOException {
        if (owners.containsKey(candidate) || Files.notExists(candidate, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isDirectory(candidate, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid staging owner");
        var file = candidate.resolve(OWNER_LOCK);
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            try (var files = Files.list(candidate)) {
                if (files.findAny().isPresent()) throw new IOException("Navigation staging owner has no lock");
            }
            Files.deleteIfExists(candidate);
            return null;
        }
        var handle = lock(file, false, false);
        if (handle == null) return null;
        owners.put(candidate, handle);
        return new OwnerCleanup(candidate);
    }

    private final class OwnerCleanup implements Closeable {
        private final Path path;
        private boolean dataRemoved;

        OwnerCleanup(Path path) { this.path = path; }

        @Override public void close() throws IOException {
            if (!dataRemoved) {
                try (var files = Files.list(path)) {
                    var iterator = files.iterator();
                    while (iterator.hasNext()) {
                        var file = iterator.next();
                        var name = file.getFileName().toString();
                        if (name.equals(OWNER_LOCK)) continue;
                        if (!name.matches(ID + "\\.(part|receipt|pending)") || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                            throw new IOException("Unrecognized navigation staging file " + file);
                        }
                        Files.deleteIfExists(file);
                    }
                }
                dataRemoved = true;
            }
            coordinated(() -> {
                var handle = owners.get(path);
                if (handle != null) {
                    handle.close();
                    owners.remove(path);
                }
                if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return null;
                var file = path.resolve(OWNER_LOCK);
                if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                    if (handle == null) {
                        handle = lock(file, false, false);
                        if (handle == null) throw new IOException("Navigation staging owner is still locked");
                        handle.close();
                    }
                    Files.delete(file);
                }
                Files.delete(path);
                return null;
            });
        }
    }

    final class Stage implements Closeable {
        private final Path data;
        private final Path receipt;
        private final Path pendingReceipt;
        private final long reservation;

        Stage(long reservation) {
            String id = UUID.randomUUID().toString();
            this.reservation = reservation;
            data = owner.resolve(id + ".part");
            receipt = owner.resolve(id + ".receipt");
            pendingReceipt = owner.resolve(id + ".pending");
        }

        Path data() { return data; }

        void promote(String hash) throws IOException {
            var target = path(hash);
            writeReceipt(reservation + "\n" + hash);
            Files.move(data, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            DurableFiles.forceDirectory(target.getParent());
        }

        private void writeReceipt(String contents) throws IOException {
            Files.writeString(pendingReceipt, contents, StandardOpenOption.CREATE_NEW);
            DurableFiles.replace(pendingReceipt, receipt);
        }

        @Override public void close() throws IOException {
            coordinated(() -> {
                Files.deleteIfExists(data);
                Files.deleteIfExists(pendingReceipt);
                Files.deleteIfExists(receipt);
                return null;
            });
        }
    }

    Stage reserve(long length, long budget, IoCancellation cancellation) throws IOException {
        if (length <= 0 || length > budget) return null;
        return coordinated(() -> {
            cancellation.check();
            if (closed) return null;
            long usable = Files.getFileStore(directory).getUsableSpace();
            var usage = usage(cancellation);
            if (!fits(0, usage.staged(), length, budget) || !fits(0, usage.unwritten(), length, usable)) return null;
            long occupied = usage.occupied();
            for (var entry : usage.completed()) {
                if (fits(occupied, usage.staged(), length, budget)) break;
                long bytes = Files.size(entry);
                if (deleteEntry(entry)) occupied -= bytes;
            }
            if (!fits(occupied, usage.staged(), length, budget)) return null;

            var stage = new Stage(length);
            try {
                stage.writeReceipt(Long.toString(length));
                Files.createFile(stage.data());
                return stage;
            } catch (IOException | RuntimeException failure) {
                retainCleanup("Unfinished navigation reservation", stage);
                throw failure;
            }
        });
    }

    static boolean fits(long occupied, long pending, long requested, long capacity) {
        return occupied >= 0 && pending >= 0 && requested >= 0 && occupied <= capacity
            && pending <= capacity - occupied && requested <= capacity - occupied - pending;
    }

    private record Usage(long occupied, long staged, long unwritten, List<Path> completed) {}

    private Usage usage(IoCancellation cancellation) throws IOException {
        long occupied = 0, staged = 0, unwritten = 0;
        var completed = new ArrayList<Path>();
        try (var files = Files.list(directory)) {
            var iterator = files.iterator();
            while (iterator.hasNext()) {
                cancellation.check();
                var file = iterator.next();
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                occupied = Math.addExact(occupied, Files.size(file));
                if (file.getFileName().toString().matches(HASH + "\\.bin")) completed.add(file);
            }
        }
        try (var directories = Files.list(staging)) {
            var iterator = directories.iterator();
            while (iterator.hasNext()) {
                var process = iterator.next();
                if (!Files.isDirectory(process, LinkOption.NOFOLLOW_LINKS)) continue;
                try (var files = Files.list(process)) {
                    var contents = files.iterator();
                    while (contents.hasNext()) {
                        cancellation.check();
                        var file = contents.next();
                        var name = file.getFileName().toString();
                        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || name.equals(OWNER_LOCK)) continue;
                        if (name.matches(ID + "\\.receipt")) {
                            var part = process.resolve(name.substring(0, 36) + ".part");
                            long actual = regularSize(part);
                            var lines = Files.size(file) <= 128 ? Files.readAllLines(file) : List.<String>of();
                            if (lines.isEmpty()) throw new IOException("Invalid navigation reservation " + file);
                            long reserved = Long.parseLong(lines.getFirst());
                            if (reserved <= 0 || lines.size() > 2
                                    || (lines.size() == 2 && !lines.get(1).matches(HASH))) {
                                throw new IOException("Invalid navigation reservation " + file);
                            }
                            if (lines.size() == 2 && Files.notExists(part, LinkOption.NOFOLLOW_LINKS)
                                    && Files.isRegularFile(path(lines.get(1)), LinkOption.NOFOLLOW_LINKS)) continue;
                            staged = Math.addExact(staged, Math.max(actual, reserved));
                            unwritten = Math.addExact(unwritten, Math.max(0, reserved - actual));
                        } else if (!name.matches(ID + "\\.part") || Files.notExists(
                                process.resolve(name.substring(0, 36) + ".receipt"), LinkOption.NOFOLLOW_LINKS)) {
                            occupied = Math.addExact(occupied, regularSize(file));
                        }
                    }
                }
            }
        }
        completed.sort(Comparator.comparingLong(path -> path.toFile().lastModified()));
        return new Usage(occupied, staged, unwritten, completed);
    }

    private static long regularSize(Path file) throws IOException {
        try { return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ? Files.size(file) : 0; }
        catch (NoSuchFileException absent) { return 0; }
    }

    private boolean deleteEntry(Path file) throws IOException {
        String hash = file.getFileName().toString().substring(0, 64);
        try (var exclusive = exclusive(hash)) {
            return exclusive != null && Files.deleteIfExists(file);
        }
    }

    Closeable pin(String hash) throws IOException {
        return coordinated(() -> {
            Path key = lockPath(hash);
            var prior = entries.get(key);
            if (prior != null) {
                if (!prior.shared || prior.references == 0)
                    throw new NavigationCapacityException(NavigationCapacityException.Reason.BUSY);
                prior.references++;
                return new EntryPin(key, prior);
            }
            var pin = acquire(key, true);
            if (pin == null) throw new NavigationCapacityException(NavigationCapacityException.Reason.BUSY);
            return pin;
        });
    }

    private Closeable exclusive(String hash) throws IOException {
        Path key = lockPath(hash);
        return entries.containsKey(key) ? null : acquire(key, false);
    }

    private Closeable acquire(Path key, boolean shared) throws IOException {
        var handle = lock(key, shared, true);
        if (handle == null) return null;
        var entry = new EntryLock(handle, shared);
        entries.put(key, entry);
        return new EntryPin(key, entry);
    }

    private static final class EntryLock {
        final LockHandle handle;
        final boolean shared;
        int references = 1;

        EntryLock(LockHandle handle, boolean shared) {
            this.handle = handle;
            this.shared = shared;
        }
    }

    private record LockHandle(FileChannel channel, FileLock lock) implements Closeable {
        @Override public void close() throws IOException {
            if (lock.isValid()) lock.release();
            channel.close();
        }
    }

    private static final class EntryPin implements Closeable {
        private final Path key;
        private final EntryLock entry;
        private boolean released;

        EntryPin(Path key, EntryLock entry) {
            this.key = key;
            this.entry = entry;
        }

        @Override public void close() throws IOException {
            synchronized (coordination) {
                if (!released) {
                    released = true;
                    entry.references--;
                }
                if (entry.references == 0 && entries.get(key) == entry) {
                    entry.handle.close();
                    entries.remove(key);
                }
            }
        }
    }

    private static LockHandle lock(Path file, boolean shared, boolean create) throws IOException {
        if (!create && !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid cache lock " + file);
        var channel = create ? FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS) : FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        boolean locked = false;
        try {
            var lock = channel.tryLock(0, Long.MAX_VALUE, shared);
            locked = lock != null;
            return locked ? new LockHandle(channel, lock) : null;
        } catch (OverlappingFileLockException busy) {
            return null;
        } finally {
            if (!locked) channel.close();
        }
    }

    <T> T coordinated(Operation<T> operation) throws IOException {
        synchronized (coordination) {
            try (var channel = FileChannel.open(directory.resolve("coordination.lock"), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS); var mutex = channel.lock()) {
                return operation.run();
            }
        }
    }

    @FunctionalInterface
    interface Operation<T> { T run() throws IOException; }

    Closeable replace(Stage stage, String hash, IoCancellation cancellation, boolean pinAfter) throws IOException {
        cancellation.check();
        DurableFiles.forceFile(stage.data());
        return coordinated(() -> {
            cancellation.check();
            try (var exclusive = exclusive(hash)) {
                if (exclusive == null) return null;
                stage.promote(hash);
            }
            return pinAfter ? acquire(lockPath(hash), true) : null;
        });
    }

    void removeIfUnchanged(String hash, java.nio.file.attribute.BasicFileAttributes invalid) throws IOException {
        coordinated(() -> {
            var file = path(hash);
            try (var exclusive = exclusive(hash)) {
                if (exclusive != null && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    var current = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (java.util.Objects.equals(invalid.fileKey(), current.fileKey()) && invalid.size() == current.size()
                            && invalid.lastModifiedTime().equals(current.lastModifiedTime())) Files.delete(file);
                }
            }
            return null;
        });
    }

    private Path lockPath(String hash) {
        path(hash);
        return entryLocks.resolve(hash + ".lock");
    }

    Path path(String hash) {
        if (!hash.matches(HASH)) throw new IllegalArgumentException("Invalid graph hash");
        return directory.resolve(hash + ".bin");
    }

    void retainCleanup(String resource, Closeable owned) {
        var receipt = new ClientNavigationRetirement.CleanupReceipt(resource, executor -> CompletableFuture.runAsync(() -> {
            try { owned.close(); }
            catch (IOException failure) { throw new java.util.concurrent.CompletionException(failure); }
        }, executor)).start();
        synchronized (retiring) {
            retiring.add(receipt);
            receipt.thenRun(() -> {
                synchronized (retiring) { retiring.remove(receipt); }
            });
        }
    }

    CompletableFuture<Void> settled() {
        synchronized (retiring) {
            return CompletableFuture.allOf(retiring.toArray(CompletableFuture[]::new));
        }
    }

    @Override public void close() throws IOException {
        closed = true;
        cleanup.close();
    }
}

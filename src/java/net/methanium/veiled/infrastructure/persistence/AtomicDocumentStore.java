package net.methanium.veiled.infrastructure.persistence;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

public final class AtomicDocumentStore<T> {
    @FunctionalInterface
    public interface Decoder<T> {
        T decode(byte[] bytes) throws IOException;
    }

    public interface FileOperations {
        default void atomicReplace(Path staging, Path target) throws IOException {
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }

        default void forceFile(Path file) throws IOException { DurableFiles.forceFile(file); }
        default void forceDirectory(Path directory) throws IOException { DurableFiles.forceDirectory(directory); }
        default void deleteStaging(Path staging) throws IOException { Files.deleteIfExists(staging); }
    }

    public static final class Snapshot<T> {
        private final T value;
        private final byte[] bytes;
        private final String sha256;

        private Snapshot(byte[] bytes, T value) {
            this.value = Objects.requireNonNull(value);
            this.bytes = bytes.clone();
            this.sha256 = PackageHashes.sha256(this.bytes);
        }

        public T value() { return value; }
        public byte[] bytes() { return bytes.clone(); }
        public String sha256() { return sha256; }
    }

    public static final class Attempt<T> {
        private final AtomicDocumentStore<T> owner;
        private final WriteIdentity identity;
        private final Optional<Snapshot<T>> prior;
        private final Snapshot<T> candidate;

        private Attempt(AtomicDocumentStore<T> owner, WriteIdentity identity, Optional<Snapshot<T>> prior, Snapshot<T> candidate) {
            this.owner = owner;
            this.identity = identity;
            this.prior = prior;
            this.candidate = candidate;
        }

        public WriteIdentity identity() { return identity; }
        public Optional<Snapshot<T>> prior() { return prior; }
        public Snapshot<T> candidate() { return candidate; }
    }

    private final Path path;
    private final int maxBytes;
    private final Decoder<T> decoder;
    private final FileOperations files;

    public AtomicDocumentStore(Path path, int maxBytes, Decoder<T> decoder) {
        this(path, maxBytes, decoder, new FileOperations() {});
    }

    public AtomicDocumentStore(Path path, int maxBytes, Decoder<T> decoder, FileOperations files) {
        this.path = path.toAbsolutePath().normalize();
        this.maxBytes = maxBytes;
        this.decoder = Objects.requireNonNull(decoder);
        this.files = Objects.requireNonNull(files);
    }

    public Optional<byte[]> readBytes() throws IOException { return readBytes(path); }

    public Optional<Snapshot<T>> read() throws IOException {
        var bytes = readBytes();
        if (bytes.isEmpty()) return Optional.empty();
        return Optional.of(decode(bytes.orElseThrow()));
    }

    public static <T> Snapshot<T> snapshot(byte[] bytes, T value) { return new Snapshot<>(bytes, value); }

    public Attempt<T> prepare(String scope, UUID operationId, Optional<Snapshot<T>> prior, byte[] candidateBytes)
            throws IOException {
        var candidate = decode(candidateBytes);
        return new Attempt<>(this, new WriteIdentity(scope, operationId, candidate.sha256(), prior.map(Snapshot::sha256)),
            prior, candidate);
    }

    public DurableWriteResult<Snapshot<T>> write(Attempt<T> attempt) { return settle(attempt, true); }

    public DurableWriteResult<Snapshot<T>> reconcile(Attempt<T> attempt) { return settle(attempt, false); }

    public void retainBackup(Path target, byte[] bytes) throws IOException {
        if (bytes.length > maxBytes) throw new IOException("Document exceeds size limit: " + target);
        DurableFiles.createDirectories(target.toAbsolutePath().getParent());
        var warnings = new ArrayList<StorageWarning>();
        if (readBytes(target).isEmpty()) {
            writeStaged(target, bytes, warnings, (staging, destination) -> {
                try {
                    Files.createLink(destination, staging);
                } catch (IOException failure) {
                    if (!matches(readBytes(destination), bytes)) throw failure;
                }
            });
        }

        if (!matches(readBytes(target), bytes)) throw new IOException("Backup content differs: " + target);
        files.forceFile(target);
        files.forceDirectory(target.toAbsolutePath().getParent());
        warnings.forEach(warning -> System.getLogger(AtomicDocumentStore.class.getName())
            .log(System.Logger.Level.WARNING, warning.operation(), warning.cause()));
    }

    private DurableWriteResult<Snapshot<T>> settle(Attempt<T> attempt, boolean write) {
        if (attempt.owner != this) throw new IllegalArgumentException("Attempt belongs to another document store");
        var warnings = new ArrayList<StorageWarning>();
        DurableWriteResult<Snapshot<T>> result = null;
        try {
            DurableFiles.createDirectories(path.getParent());
            try (var channel = FileChannel.open(path.resolveSibling(path.getFileName() + ".lock"),
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                    var lock = channel.tryLock()) {
                if (lock == null) throw new IOException("Document is locked: " + path);
                result = settleLocked(attempt, write, warnings);
            }
        } catch (OverlappingFileLockException failure) {
            return new DurableWriteResult.Unresolved<>(attempt.identity(), new IOException("Document is locked: " + path, failure), warnings);
        } catch (IOException failure) {
            if (result == null) return new DurableWriteResult.Unresolved<>(attempt.identity(), failure, warnings);
            warnings.add(new StorageWarning("Close document lock", failure));
        }

        return switch (Objects.requireNonNull(result)) {
            case DurableWriteResult.Committed<Snapshot<T>> committed ->
                new DurableWriteResult.Committed<>(committed.value(), warnings);
            case DurableWriteResult.NotCommitted<Snapshot<T>> rejected ->
                new DurableWriteResult.NotCommitted<>(rejected.retained(), rejected.cause(), warnings);
            case DurableWriteResult.Unresolved<Snapshot<T>> uncertain ->
                new DurableWriteResult.Unresolved<>(uncertain.attempt(), uncertain.cause(), warnings);
        };
    }

    private DurableWriteResult<Snapshot<T>> settleLocked(Attempt<T> attempt, boolean write, List<StorageWarning> warnings)
            throws IOException {
        var current = readBytes();
        var candidate = attempt.candidate.bytes;
        var prior = attempt.prior;
        if (matches(current, candidate)) return confirmCandidate(attempt, warnings);
        if (!matchesPrior(current, prior)) {
            return new DurableWriteResult.Unresolved<>(attempt.identity(), new IOException("Document changed: " + path), warnings);
        }
        if (!write) return confirmPrior(attempt, new IOException("Prior document retained: " + path), warnings);

        try {
            if (prior.isPresent()) {
                Path previous = path.resolveSibling(path.getFileName() + ".previous");
                var priorBytes = prior.orElseThrow().bytes;
                writeStaged(previous, priorBytes, warnings, files::atomicReplace);
                if (!matches(readBytes(previous), priorBytes)) throw new IOException("Could not verify previous document: " + previous);
                files.forceDirectory(path.getParent());
            }

            writeStaged(path, candidate, warnings, files::atomicReplace);
        } catch (IOException failure) {
            current = readBytes();
            if (matches(current, candidate)) return confirmCandidate(attempt, warnings);
            if (matchesPrior(current, prior)) return confirmPrior(attempt, failure, warnings);
            return new DurableWriteResult.Unresolved<>(attempt.identity(), failure, warnings);
        }

        return confirmCandidate(attempt, warnings);
    }

    private DurableWriteResult<Snapshot<T>> confirmCandidate(Attempt<T> attempt, List<StorageWarning> warnings)
            throws IOException {
        files.forceFile(path);
        files.forceDirectory(path.getParent());
        if (!matches(readBytes(), attempt.candidate.bytes)) throw new IOException("Could not verify committed document: " + path);
        return new DurableWriteResult.Committed<>(attempt.candidate, warnings);
    }

    private DurableWriteResult<Snapshot<T>> confirmPrior(Attempt<T> attempt, IOException failure,
            List<StorageWarning> warnings) throws IOException {
        if (attempt.prior.isPresent()) files.forceFile(path);
        files.forceDirectory(path.getParent());
        if (!matchesPrior(readBytes(), attempt.prior)) throw new IOException("Could not verify retained document: " + path, failure);
        return new DurableWriteResult.NotCommitted<>(attempt.prior, failure, warnings);
    }

    @FunctionalInterface
    private interface StagedPublication {
        void publish(Path staging, Path target) throws IOException;
    }

    private void writeStaged(Path target, byte[] bytes, List<StorageWarning> warnings, StagedPublication publication)
            throws IOException {
        var staging = Files.createTempFile(target.toAbsolutePath().getParent(), target.getFileName() + ".", ".tmp");
        try {
            Files.write(staging, bytes);
            files.forceFile(staging);
            publication.publish(staging, target);
        } finally {
            try {
                files.deleteStaging(staging);
            } catch (IOException cleanup) {
                warnings.add(new StorageWarning("Delete staging file " + staging, cleanup));
            }
        }
    }

    private Snapshot<T> decode(byte[] bytes) throws IOException {
        if (bytes.length > maxBytes) throw new IOException("Document exceeds size limit: " + path);
        byte[] frozen = bytes.clone();
        return snapshot(frozen, decoder.decode(frozen.clone()));
    }

    private Optional<byte[]> readBytes(Path file) throws IOException {
        return readBytes(file, maxBytes);
    }

    public static Optional<byte[]> readBytes(Path file, int maxBytes) throws IOException {
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        }
        if (!attributes.isRegularFile() || attributes.size() > maxBytes) throw new IOException("Invalid document file: " + file);
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(Math.addExact(maxBytes, 1));
            if (bytes.length > maxBytes) throw new IOException("Document exceeds size limit: " + file);
            return Optional.of(bytes);
        }
    }

    private static boolean matches(Optional<byte[]> current, byte[] expected) {
        return current.isPresent() && Arrays.equals(current.orElseThrow(), expected);
    }

    private static boolean matchesPrior(Optional<byte[]> current, Optional<? extends Snapshot<?>> prior) {
        return prior.isPresent() ? matches(current, prior.orElseThrow().bytes()) : current.isEmpty();
    }
}

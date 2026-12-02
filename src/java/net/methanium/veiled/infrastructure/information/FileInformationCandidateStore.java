package net.methanium.veiled.infrastructure.information;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.lang.ref.Cleaner;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.game.knowledge.information.domain.InformationCandidateSet;
import net.methanium.veiled.game.knowledge.information.domain.InformationCandidateStore;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

public final class FileInformationCandidateStore implements InformationCandidateStore {
    private static final int PAGE_BYTES = 4 * 1024 * 1024;
    private static final int INDEX_BYTES = Long.BYTES + Integer.BYTES;
    private static final int UNIQUE_BUCKETS = 1 << 16;
    private static final int CLEANUP_BATCH = 16;
    private static final Cleaner CLEANER = Cleaner.create();
    private final Path temporaryRoot;
    private final WorldIoExecutor io;
    private final Set<TemporaryFiles> owned = new HashSet<>();
    private final Set<TemporaryFiles> released = new LinkedHashSet<>();
    private WorldIoExecutor.Submission<Void> cleanup;
    private CompletableFuture<Void> shutdown;
    private static final Gson VALUES = new GsonBuilder().disableJdkUnsafe().registerTypeAdapter(InformationSubject.class,
        new TypeAdapter<InformationSubject>() {
            @Override
            public void write(JsonWriter out, InformationSubject subject) throws IOException {
                out.beginArray();
                for (var player : subject.players()) out.value(player.toString());
                out.endArray();
            }

            @Override
            public InformationSubject read(JsonReader in) throws IOException {
                var players = new ArrayList<UUID>();
                in.beginArray();
                while (in.hasNext()) players.add(UUID.fromString(in.nextString()));
                in.endArray();
                return switch (players.size()) {
                    case 0 -> InformationSubject.none();
                    case 1 -> InformationSubject.player(players.getFirst());
                    default -> InformationSubject.players(players);
                };
            }
        }.nullSafe()).create();

    public FileInformationCandidateStore() {
        this(Path.of(System.getProperty("java.io.tmpdir")));
    }

    FileInformationCandidateStore(Path temporaryRoot) {
        this(temporaryRoot, new WorldIoExecutor("Veiled-Information-IO", 16));
    }

    FileInformationCandidateStore(Path temporaryRoot, WorldIoExecutor io) {
        this.temporaryRoot = temporaryRoot;
        this.io = io;
    }

    public synchronized void tickCleanup() {
        if (shutdown != null || released.isEmpty() || cleanup != null && !cleanup.workerFinished().isDone()) return;

        // Snapshot releases before submission so cleanup follows every admitted operation for this batch.
        var batch = released.stream().limit(CLEANUP_BATCH).toList();
        cleanup = io.submit(() -> {
            for (var files : batch) {
                try {
                    delete(files);
                } catch (IOException failure) {
                    System.getLogger(FileInformationCandidateStore.class.getName()).log(System.Logger.Level.WARNING,
                        "Candidate spill cleanup failed; will retry at shutdown for " + files.directory, failure);
                }
            }
            return null;
        });
        if (cleanup.admitted()) released.removeAll(batch);
    }

    public synchronized CompletableFuture<Void> shutdownAfter(CompletableFuture<?> readers) {
        if (shutdown == null) {
            var drained = readers.handle((ignored, failure) -> io.drain()).thenCompose(completion -> completion);
            // Keep cleanup alive after the server thread returns. A forced JVM exit can leave spills in the temp directory.
            shutdown = CompletableFuture.runAsync(() -> {
                drained.join();
                deleteRemaining();
            }, task -> Thread.ofPlatform().name("Veiled-Information-Cleanup").daemon(false).start(task));
        }
        return shutdown.copy();
    }

    private void delete(TemporaryFiles files) throws IOException {
        Files.deleteIfExists(files.data());
        Files.deleteIfExists(files.index());
        Files.deleteIfExists(files.directory);
        synchronized (this) {
            owned.remove(files);
        }
    }

    private void deleteRemaining() {
        List<TemporaryFiles> remaining;
        synchronized (this) {
            remaining = List.copyOf(owned);
            released.clear();
        }
        IOException failed = null;
        for (var files : remaining) {
            try {
                delete(files);
            } catch (IOException failure) {
                if (failed == null) failed = new IOException("Could not delete all candidate spills");
                failed.addSuppressed(failure);
            }
        }
        if (failed != null) throw new UncheckedIOException(failed);
    }

    private synchronized void release(TemporaryFiles files) {
        files.released = true;
        if (shutdown == null && owned.contains(files)) released.add(files);
    }

    @Override
    public UniqueValues openUniqueValues() {
        return new UniqueValues() {
            private final Storage storage = new Storage();

            @Override
            public ExactWork<List<InformationValue>> beginFilter(List<InformationValue> page) {
                return io(storage.files, () -> storage.distinct(page));
            }

            @Override
            public void close() {
                storage.release();
            }
        };
    }

    @Override
    public Writer open() {
        return new Writer() {
            private final Storage storage = new Storage();
            private long pages;
            private boolean appendPending;
            private volatile boolean sealed;

            @Override
            public ExactWork<Void> append(List<InformationValue> page) {
                if (sealed || appendPending || page.isEmpty() || page.size() > InformationCandidateSet.PAGE_SIZE) {
                    throw new IllegalStateException("Invalid candidate page append");
                }
                var values = List.copyOf(page);
                appendPending = true;
                long pageIndex = pages;
                return io(storage.files, () -> {
                    if (sealed) throw new IllegalStateException("Candidate page writer is closed");
                    storage.write(pageIndex, values);
                    return null;
                }).map(ignored -> {
                    pages = Math.incrementExact(pages);
                    appendPending = false;
                    return null;
                });
            }

            @Override
            public Reader seal() {
                if (sealed || appendPending || pages == 0) throw new IllegalStateException("Cannot seal candidate page writer");
                sealed = true;
                long count = pages;
                return page -> {
                    if (page < 0 || page >= count) throw new IndexOutOfBoundsException("Candidate page " + page);
                    return io(storage.files, () -> storage.read(page));
                };
            }

            @Override
            public void cancel() {
                if (!sealed) {
                    sealed = true;
                    storage.release();
                }
            }
        };
    }

    private <T> ExactWork<T> io(TemporaryFiles files, Callable<T> action) {
        return new ExactWork<>() {
            private WorldIoExecutor.CancellableSubmission<T> task;
            private boolean complete;
            private boolean cancelled;
            private T value;

            @Override
            public boolean advance(ResolutionWorkBudget budget) {
                if (cancelled) throw new IllegalStateException("Cancelled candidate page I/O");
                if (complete) return true;
                if (task == null) {
                    if (!budget.trySpend()) return false;
                    synchronized (FileInformationCandidateStore.this) {
                        if (files.released) throw new IllegalStateException("Released candidate page storage");
                        task = io.submitCancellable(action, () -> {});
                    }
                }
                if (!task.completion().isDone() && !budget.allowsBlocking()) return false;
                if (!budget.trySpend()) return false;
                value = task.completion().join();
                complete = true;
                return true;
            }

            @Override
            public T completedValue() {
                if (!complete) throw new IllegalStateException("Candidate page I/O is incomplete");
                return value;
            }

            @Override
            public void cancel() {
                cancelled = true;
                if (task != null) task.cancel();
            }
        };
    }

    private final class Storage {
        private final TemporaryFiles files = new TemporaryFiles();
        private final Cleaner.Cleanable cleanable;

        Storage() {
            var owner = FileInformationCandidateStore.this;
            var files = this.files;
            cleanable = CLEANER.register(this, () -> owner.release(files));
        }

        void release() {
            cleanable.clean();
            java.lang.ref.Reference.reachabilityFence(this);
        }

        private static byte[] encode(List<InformationValue> values) throws IOException {
            var bytes = new ByteArrayOutputStream();
            var bounded = new OutputStream() {
                @Override
                public void write(int value) throws IOException {
                    checkLength(1);
                    bytes.write(value);
                }

                @Override
                public void write(byte[] values, int offset, int length) throws IOException {
                    checkLength(length);
                    bytes.write(values, offset, length);
                }

                private void checkLength(int length) throws IOException {
                    if (length > PAGE_BYTES - bytes.size()) throw new IOException("Information candidate page exceeds byte capacity");
                }
            };
            try (var out = new JsonWriter(new OutputStreamWriter(bounded, StandardCharsets.UTF_8.newEncoder()))) {
                out.beginArray();
                for (var value : values) VALUES.toJson(value, InformationValue.class, out);
                out.endArray();
            }

            return bytes.toByteArray();
        }

        private void prepareFiles() throws IOException {
            if (files.directory != null) return;
            files.directory = Files.createTempDirectory(temporaryRoot, "veiled-information-");
            synchronized (FileInformationCandidateStore.this) {
                owned.add(files);
                if (files.released && shutdown == null) released.add(files);
            }
        }

        void write(long page, List<InformationValue> values) throws IOException {
            byte[] bytes = encode(values);
            prepareFiles();
            try (var data = new RandomAccessFile(files.data().toFile(), "rw");
                 var index = new RandomAccessFile(files.index().toFile(), "rw")) {
                long offset = data.length();
                data.seek(offset);
                data.write(bytes);
                index.seek(Math.multiplyExact(page, INDEX_BYTES));
                index.writeLong(offset);
                index.writeInt(bytes.length);
            } finally {
                java.lang.ref.Reference.reachabilityFence(this);
            }
        }

        List<InformationValue> distinct(List<InformationValue> values) throws Exception {
            if (values.isEmpty()) return List.of();
            prepareFiles();
            var digest = MessageDigest.getInstance("SHA-256");
            var accepted = new ArrayList<InformationValue>(values.size());
            try (var data = new RandomAccessFile(files.data().toFile(), "rw");
                 var index = new RandomAccessFile(files.index().toFile(), "rw")) {
                if (index.length() == 0) index.write(new byte[UNIQUE_BUCKETS * Long.BYTES]);
                for (var value : values) {
                    byte[] bytes = encode(List.of(value));
                    byte[] hash = digest.digest(bytes);
                    long bucket = (Byte.toUnsignedInt(hash[0]) * 256L + Byte.toUnsignedInt(hash[1])) * Long.BYTES;
                    index.seek(bucket);
                    long head = index.readLong();
                    if (contains(data, head, hash, bytes)) continue;
                    long offset = data.length();
                    data.seek(offset);
                    data.writeLong(head);
                    data.write(hash);
                    data.writeInt(bytes.length);
                    data.write(bytes);
                    index.seek(bucket);
                    index.writeLong(Math.incrementExact(offset));
                    accepted.add(value);
                }
                return List.copyOf(accepted);
            } finally {
                java.lang.ref.Reference.reachabilityFence(this);
            }
        }

        private static boolean contains(RandomAccessFile data, long offset, byte[] hash, byte[] bytes) throws IOException {
            var existingHash = new byte[hash.length];
            while (offset != 0) {
                data.seek(offset - 1);
                offset = data.readLong();
                data.readFully(existingHash);
                int length = data.readInt();
                if (length != bytes.length || !Arrays.equals(existingHash, hash)) continue;
                var existing = new byte[length];
                data.readFully(existing);
                if (Arrays.equals(bytes, existing)) return true;
            }
            return false;
        }

        List<InformationValue> read(long page) throws IOException {
            try (var index = new RandomAccessFile(files.index().toFile(), "r");
                 var data = new RandomAccessFile(files.data().toFile(), "r")) {
                index.seek(Math.multiplyExact(page, INDEX_BYTES));
                long offset = index.readLong();
                int size = index.readInt();
                if (offset < 0 || size <= 0 || size > PAGE_BYTES || offset > data.length() - size) {
                    throw new IOException("Invalid candidate page index");
                }
                byte[] bytes = new byte[size];
                data.seek(offset);
                data.readFully(bytes);
                return List.copyOf(Arrays.asList(VALUES.fromJson(new String(bytes, StandardCharsets.UTF_8), InformationValue[].class)));
            } finally {
                java.lang.ref.Reference.reachabilityFence(this);
            }
        }
    }

    private static final class TemporaryFiles {
        private Path directory;
        private boolean released;

        Path data() { return directory.resolve("values"); }
        Path index() { return directory.resolve("index"); }
    }
}

package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;
import org.h2.mvstore.MVStoreException;
import org.h2.mvstore.type.ByteArrayDataType;
import org.h2.mvstore.type.StringDataType;

public final class NavigationScratchIndex implements AutoCloseable {
    private final Path path;
    private final MVStore store;
    private int changes;
    private boolean storeClosed;

    @FunctionalInterface
    public interface Encoder<T> { byte[] encode(T value) throws IOException; }

    public static final class StagedWrite implements AutoCloseable {
        private static final class Write<T> {
            private final String name;
            private final Iterator<T> rows;
            private final Function<T, String> key;
            private final Encoder<T> encoder;
            private MVMap<String, byte[]> target;

            Write(String name, Iterator<T> rows, Function<T, String> key, Encoder<T> encoder) {
                this.name = name;
                this.rows = rows;
                this.key = key;
                this.encoder = encoder;
            }

            boolean advance(NavigationScratchIndex scratch, BooleanSupplier take) throws IOException {
                if (target == null) {
                    if (!take.getAsBoolean()) return false;
                    target = scratch.map(name);
                }
                while (rows.hasNext()) {
                    if (!take.getAsBoolean()) return false;
                    var row = rows.next();
                    target.put(key.apply(row), encoder.encode(row));
                    scratch.changed();
                }
                return true;
            }
        }

        private final ArrayDeque<Write<?>> pending = new ArrayDeque<>();
        private final int cacheMegabytes;
        private NavigationScratchIndex scratch;

        public StagedWrite(int cacheMegabytes) { this.cacheMegabytes = cacheMegabytes; }

        public <T> void add(String map, Iterator<T> rows, Function<T, String> key, Encoder<T> encoder) {
            pending.addLast(new Write<>(map, rows, key, encoder));
        }

        public NavigationScratchIndex advance(BooleanSupplier take) throws IOException {
            if (scratch == null) {
                if (!take.getAsBoolean()) return null;
                scratch = new NavigationScratchIndex(Path.of(System.getProperty("java.io.tmpdir")), cacheMegabytes);
            }
            while (!pending.isEmpty()) {
                if (!pending.getFirst().advance(scratch, take)) return null;
                pending.removeFirst();
            }
            if (!take.getAsBoolean()) return null;
            scratch.flush();
            var completed = scratch;
            scratch = null;
            return completed;
        }

        public long retainedUnits() { return scratch == null ? 0 : scratch.retainedUnits(); }

        @Override public void close() throws IOException {
            if (scratch != null) scratch.close();
            scratch = null;
            pending.clear();
        }
    }

    public NavigationScratchIndex(Path directory) throws IOException {
        this(directory, 8);
    }

    public NavigationScratchIndex(Path directory, int cacheMegabytes) throws IOException {
        if (cacheMegabytes < 1) throw new IllegalArgumentException("Invalid navigation scratch cache allowance");
        path = Files.createTempFile(directory, "navigation-index-", ".mv");
        try {
            store = new MVStore.Builder().fileName(path.toString()).cacheSize(cacheMegabytes).autoCommitBufferSize(512)
                .autoCommitDisabled().open();
        } catch (RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(path), failure);
            throw failure;
        }
    }

    public long retainedUnits() {
        long bytes = Math.addExact(Math.multiplyExact((long) store.getCacheSizeUsed(), 1024 * 1024), store.getUnsavedMemory());
        return Math.addExact(bytes, 7) / 8;
    }

    public MVMap<String, byte[]> map(String name) {
        return store.openMap(name, new MVMap.Builder<String, byte[]>()
            .keyType(StringDataType.INSTANCE).valueType(ByteArrayDataType.INSTANCE));
    }

    public void clear(MVMap<String, byte[]> map) {
        map.clear();
        flush();
    }

    public void changed() {
        if (++changes == 256) flush();
    }

    public void flush() {
        try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_SCRATCH_COMMIT)) {
            store.commit();
        }
        changes = 0;
    }

    public static String key(UUID id) {
        return number(id.getMostSignificantBits() ^ Long.MIN_VALUE) + number(id.getLeastSignificantBits() ^ Long.MIN_VALUE);
    }

    public static String orderedDouble(double value) {
        long bits = Double.doubleToLongBits(value);
        return number(bits < 0 ? ~bits : bits ^ Long.MIN_VALUE);
    }

    public static String number(long value) {
        return HexFormat.of().toHexDigits(value);
    }

    @Override public void close() throws IOException {
        if (!storeClosed) {
            try {
                store.closeImmediately();
                storeClosed = true;
            } catch (MVStoreException failure) {
                throw new IOException("Could not close navigation scratch index", failure);
            }
        }
        Files.deleteIfExists(path);
    }
}

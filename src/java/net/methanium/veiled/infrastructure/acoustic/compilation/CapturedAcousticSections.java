package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticPageKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticTopologyCompiler;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.stream.LongStream;

public final class CapturedAcousticSections extends AbstractMap<Long, AcousticSectionSnapshot>
        implements PagedAcousticTopologyCompiler.Sections {
    private static final int CACHE_SECTIONS = 16;
    private final FileChannel channel;
    private final long count;
    private final LinkedHashMap<Long, AcousticSectionSnapshot> cache = new LinkedHashMap<>(16, .75f, true);
    private volatile boolean closed;
    private final ThreadLocal<net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.Work> readTrace = new ThreadLocal<>();

    CapturedAcousticSections(FileChannel channel, long count) {
        this.channel = channel;
        this.count = count;
    }

    @Override
    public AcousticSectionSnapshot section(AcousticPageKey key) {
        return get(SectionPos.asLong(key.x(), key.y(), key.z()));
    }

    @Override
    public AcousticSectionSnapshot get(Object key) {
        if (!(key instanceof Long section)) return null;
        requireOpen();
        synchronized (cache) {
            var cached = cache.get(section);
            if (cached != null) return cached;
        }
        long ordinal = find(section);
        if (ordinal < 0) return null;

        var states = new BlockState[AcousticCaptureSpool.CELLS];
        var bytes = read(offset(ordinal) + Long.BYTES, states.length * Integer.BYTES);
        for (int i = 0; i < states.length; i++) {
            var state = Block.BLOCK_STATE_REGISTRY.byId(bytes.getInt());
            if (state == null) throw new IllegalStateException("Invalid block state in captured acoustic section");
            states[i] = state;
        }
        var snapshot = AcousticSectionSnapshot.fromCapture(states);
        synchronized (cache) {
            cache.put(section, snapshot);
            if (cache.size() > CACHE_SECTIONS) cache.pollFirstEntry();
        }
        return snapshot;
    }

    @Override
    public boolean containsKey(Object key) {
        requireOpen();
        if (!(key instanceof Long section)) return false;
        synchronized (cache) {
            if (cache.containsKey(section)) return true;
        }
        return find(section) >= 0;
    }

    @Override
    public int size() { return (int) Math.min(Integer.MAX_VALUE, count); }

    long sectionCount() { return count; }

    @Override
    public Set<Long> keySet() { return new SectionSet<>(this::keyAt); }

    @Override
    public Set<Entry<Long, AcousticSectionSnapshot>> entrySet() {
        return new SectionSet<>(ordinal -> {
            long key = keyAt(ordinal);
            return new SimpleImmutableEntry<>(key, get(key));
        });
    }

    private final class SectionSet<T> extends AbstractSet<T> {
        private final java.util.function.LongFunction<T> valueAt;

        SectionSet(java.util.function.LongFunction<T> valueAt) { this.valueAt = valueAt; }

        @Override
        public int size() { return CapturedAcousticSections.this.size(); }

        @Override
        public Iterator<T> iterator() {
            return LongStream.range(0, count).mapToObj(valueAt).iterator();
        }
    }

    private long find(long key) {
        return AcousticPageKey.findOrdinal(count, ordinal -> compare(keyAt(ordinal), key));
    }

    static int compare(long first, long second) {
        int result = Integer.compare(SectionPos.x(first), SectionPos.x(second));
        if (result == 0) result = Integer.compare(SectionPos.z(first), SectionPos.z(second));
        if (result == 0) result = Integer.compare(SectionPos.y(first), SectionPos.y(second));
        return result;
    }

    private long keyAt(long ordinal) { return read(offset(ordinal), Long.BYTES).getLong(); }

    private static long offset(long ordinal) { return Math.multiplyExact(ordinal, AcousticCaptureSpool.RECORD_BYTES); }

    void traceReads(net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.Work span) {
        readTrace.set(span);
    }

    void stopTracingReads() { readTrace.remove(); }

    private ByteBuffer read(long offset, int length) {
        requireOpen();
        var bytes = ByteBuffer.allocate(length);
        var span = readTrace.get();
        long started = span == null ? 0 : System.nanoTime();
        try {
            while (bytes.hasRemaining()) {
                if (channel.read(bytes, offset + bytes.position()) < 0) throw new IOException("Truncated acoustic capture spool");
            }
            return bytes.flip();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } finally {
            if (span != null) span.blocked(System.nanoTime() - started);
        }
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("Acoustic capture source is closed");
    }

    void close() throws IOException {
        closed = true;
        cache.clear();
        if (channel != null) channel.close();
    }
}

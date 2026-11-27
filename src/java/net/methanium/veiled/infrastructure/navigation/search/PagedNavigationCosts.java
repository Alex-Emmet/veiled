package net.methanium.veiled.infrastructure.navigation.search;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.Closeable;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;

final class PagedNavigationCosts implements Closeable {
    static final double INFINITY = Double.POSITIVE_INFINITY;
    static final State UNSEEN = new State(INFINITY, INFINITY, false, false, 0, 0);
    private static final int RECORD_BYTES = Integer.BYTES + 2 * Double.BYTES + Byte.BYTES + 2 * Long.BYTES;
    private static final int GOAL = 1;
    private static final int PORTALS_INDEXED = 2;

    record State(double g, double rhs, boolean goal, boolean portalsIndexed, long pendingVersion, long witnessGeneration) {}
    private record SpillBlock(long offset, int capacity) {}

    private static final class CostPage {
        final Int2ObjectOpenHashMap<State> nodes = new Int2ObjectOpenHashMap<>();
        boolean dirty;
    }

    private final LinkedHashMap<ShardedNavigationPage.Key, CostPage> resident = new LinkedHashMap<>(16, .75f, true);
    private static final int INDEX_BUCKETS = 1024;
    private static final int INDEX_BYTES = 4 * Long.BYTES + Integer.BYTES;
    private final long[] spillBuckets = new long[INDEX_BUCKETS];
    private final int allowance;
    private final Path directory;
    private Path path;
    private RandomAccessFile file;
    private long nextOffset, residentNodes;
    private boolean retiring;

    PagedNavigationCosts(int allowance, Path directory) {
        if (allowance <= 0) throw new IllegalArgumentException("Navigation cost page allowance must be positive");
        Arrays.fill(spillBuckets, -1);
        this.allowance = allowance;
        this.directory = directory;
    }

    long retainedUnits() { return residentNodes * 5 + resident.size() + spillBuckets.length; }

    State get(NavigationNodeRef ref) throws IOException {
        if (retiring) throw new IOException("Navigation costs are retiring");
        var key = ShardedNavigationPage.Key.nodes(ref.page(), ref.shard());
        var page = page(key);
        return page == null ? UNSEEN : page.nodes.getOrDefault(ref.localId(), UNSEEN);
    }

    void put(NavigationNodeRef ref, State state) throws IOException {
        if (retiring) throw new IOException("Navigation costs are retiring");
        var key = ShardedNavigationPage.Key.nodes(ref.page(), ref.shard());
        var page = page(key);
        if (page == null) {
            evictIfFull();
            page = new CostPage();
            resident.put(key, page);
        }

        if (page.nodes.put(ref.localId(), state) == null) residentNodes++;
        page.dirty = true;
    }

    private CostPage page(ShardedNavigationPage.Key id) throws IOException {
        var cached = resident.get(id);
        if (cached != null) return cached;
        var block = spillBlock(id);
        if (block == null) return null;

        evictIfFull();
        file.seek(block.offset());
        int count = file.readInt();
        if (count <= 0 || count > block.capacity()) throw new IOException("Invalid navigation cost spill count");
        byte[] bytes = new byte[count * RECORD_BYTES];
        file.readFully(bytes);

        var records = ByteBuffer.wrap(bytes);
        var page = new CostPage();
        for (int i = 0; i < count; i++) {
            int localId = records.getInt();
            double g = records.getDouble(), rhs = records.getDouble();
            byte flags = records.get();
            long version = records.getLong();
            long witnessGeneration = records.getLong();
            page.nodes.put(localId, new State(g, rhs, (flags & GOAL) != 0, (flags & PORTALS_INDEXED) != 0, version, witnessGeneration));
        }
        resident.put(id, page);
        residentNodes += count;
        return page;
    }

    private void evictIfFull() throws IOException {
        if (resident.size() < allowance) return;
        var oldest = resident.firstEntry();
        var page = oldest.getValue();
        if (page.dirty) spill(oldest.getKey(), page);
        resident.pollFirstEntry();
        residentNodes -= page.nodes.size();
    }

    private void spill(ShardedNavigationPage.Key id, CostPage page) throws IOException {
        ensureFile();
        int count = page.nodes.size();
        var block = spillBlock(id);
        if (block == null || count > block.capacity()) {
            int capacity = count == 1 ? 1 : Integer.highestOneBit(count - 1) << 1;
            block = new SpillBlock(nextOffset, capacity);
            nextOffset = Math.addExact(nextOffset, Integer.BYTES + RECORD_BYTES * (long) capacity);
        }

        var records = ByteBuffer.allocate(Integer.BYTES + count * RECORD_BYTES).putInt(count);
        for (var entry : page.nodes.int2ObjectEntrySet()) {
            var state = entry.getValue();
            int flags = (state.goal() ? GOAL : 0) | (state.portalsIndexed() ? PORTALS_INDEXED : 0);
            records.putInt(entry.getIntKey()).putDouble(state.g()).putDouble(state.rhs()).put((byte) flags).putLong(state.pendingVersion()).putLong(state.witnessGeneration());
        }
        file.seek(block.offset());
        file.write(records.array());
        indexSpill(id, block);
    }

    private int bucket(ShardedNavigationPage.Key id) {
        return Math.floorMod(id.hashCode(), INDEX_BUCKETS);
    }

    private long findSpill(ShardedNavigationPage.Key id) throws IOException {
        long offset = spillBuckets[bucket(id)];
        while (offset != -1) {
            file.seek(offset);
            long page = file.readLong(), shard = file.readLong(), next = file.readLong();
            if (page == id.coordinate().value() && shard == id.shard()) return offset;
            offset = next;
        }
        return -1;
    }

    private SpillBlock spillBlock(ShardedNavigationPage.Key id) throws IOException {
        long offset = findSpill(id);
        if (offset == -1) return null;
        file.seek(offset + 3 * Long.BYTES);
        return new SpillBlock(file.readLong(), file.readInt());
    }

    private void indexSpill(ShardedNavigationPage.Key id, SpillBlock block) throws IOException {
        long offset = findSpill(id);
        int bucket = bucket(id);
        if (offset == -1) {
            offset = nextOffset;
            nextOffset = Math.addExact(nextOffset, INDEX_BYTES);
            file.seek(offset);
            file.writeLong(id.coordinate().value());
            file.writeLong(id.shard());
            file.writeLong(spillBuckets[bucket]);
            file.writeLong(block.offset());
            file.writeInt(block.capacity());
            spillBuckets[bucket] = offset;
        } else {
            file.seek(offset + 3 * Long.BYTES);
            file.writeLong(block.offset());
            file.writeInt(block.capacity());
        }
    }

    private void ensureFile() throws IOException {
        if (file != null) return;
        if (path == null) path = Files.createTempFile(directory, "veiled-navigation-costs-", ".tmp");
        file = new RandomAccessFile(path.toFile(), "rw");
    }

    @Override public void close() throws IOException {
        retiring = true;
        resident.clear();
        Arrays.fill(spillBuckets, -1);
        residentNodes = 0;
        if (file != null) {
            file.close();
            file = null;
        }
        if (path != null) {
            Files.deleteIfExists(path);
            path = null;
        }
    }
}

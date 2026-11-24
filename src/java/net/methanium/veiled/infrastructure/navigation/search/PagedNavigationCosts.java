package net.methanium.veiled.infrastructure.navigation.search;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.Closeable;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;

final class PagedNavigationCosts implements Closeable {
    static final double INFINITY = Double.POSITIVE_INFINITY;
    static final State UNSEEN = new State(INFINITY, INFINITY, false, false, 0);
    private static final int RECORD_BYTES = Integer.BYTES + 2 * Double.BYTES + Byte.BYTES + Long.BYTES;
    private static final int GOAL = 1;
    private static final int PORTALS_INDEXED = 2;

    record State(double g, double rhs, boolean goal, boolean portalsIndexed, long pendingVersion) {}
    private record SpillBlock(long offset, int capacity) {}

    private static final class CostPage {
        final Int2ObjectOpenHashMap<State> nodes = new Int2ObjectOpenHashMap<>();
        boolean dirty;
    }

    private final LinkedHashMap<ShardedNavigationPage.Key, CostPage> resident = new LinkedHashMap<>(16, .75f, true);
    private final HashMap<ShardedNavigationPage.Key, SpillBlock> spilled = new HashMap<>();
    private final int allowance;
    private final Path directory;
    private Path path;
    private RandomAccessFile file;
    private long nextOffset, residentNodes;

    PagedNavigationCosts(int allowance, Path directory) {
        if (allowance <= 0) throw new IllegalArgumentException("Navigation cost page allowance must be positive");
        this.allowance = allowance;
        this.directory = directory;
    }

    long retainedUnits() { return residentNodes * 4 + resident.size() + spilled.size(); }

    State get(NavigationNodeRef ref) throws IOException {
        var key = ShardedNavigationPage.Key.nodes(ref.page(), ref.shard());
        var page = page(key);
        return page == null ? UNSEEN : page.nodes.getOrDefault(ref.localId(), UNSEEN);
    }

    void put(NavigationNodeRef ref, State state) throws IOException {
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
        var block = spilled.get(id);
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
            page.nodes.put(localId, new State(g, rhs, (flags & GOAL) != 0, (flags & PORTALS_INDEXED) != 0, version));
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
        var block = spilled.get(id);
        if (block == null || count > block.capacity()) {
            int capacity = count == 1 ? 1 : Integer.highestOneBit(count - 1) << 1;
            block = new SpillBlock(nextOffset, capacity);
            nextOffset = Math.addExact(nextOffset, Integer.BYTES + RECORD_BYTES * (long) capacity);
        }

        var records = ByteBuffer.allocate(Integer.BYTES + count * RECORD_BYTES).putInt(count);
        for (var entry : page.nodes.int2ObjectEntrySet()) {
            var state = entry.getValue();
            int flags = (state.goal() ? GOAL : 0) | (state.portalsIndexed() ? PORTALS_INDEXED : 0);
            records.putInt(entry.getIntKey()).putDouble(state.g()).putDouble(state.rhs()).put((byte) flags).putLong(state.pendingVersion());
        }
        file.seek(block.offset());
        file.write(records.array());
        spilled.put(id, block);
    }

    private void ensureFile() throws IOException {
        if (file != null) return;
        path = Files.createTempFile(directory, "veiled-navigation-costs-", ".tmp");
        file = new RandomAccessFile(path.toFile(), "rw");
    }

    @Override public void close() throws IOException {
        resident.clear();
        spilled.clear();
        residentNodes = 0;
        if (path == null) return;

        var owned = path;
        path = null;
        try (Closeable cleanup = () -> Files.deleteIfExists(owned); var handle = file) {
            file = null;
        }
    }
}

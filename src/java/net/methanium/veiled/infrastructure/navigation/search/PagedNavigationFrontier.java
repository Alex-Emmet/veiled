package net.methanium.veiled.infrastructure.navigation.search;

import static net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex.number;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.minecraft.core.BlockPos;
import org.h2.mvstore.MVMap;

final class PagedNavigationFrontier implements AutoCloseable {
    record Entry(NavigationNodeRef ref, NavigationPriority key, long version) {}
    record Dependency(String cursor, NavigationNodeRef ref) {}

    private static final int NODE_BYTES = 2 * Long.BYTES + Integer.BYTES;
    private static final byte[] PRESENT = new byte[0];
    private final Path directory;
    private final int cacheMegabytes;
    private NavigationScratchIndex storage;
    private MVMap<String, byte[]> heap, dirtyOrder, dirtyMembers, portals;
    private long heapSize, dirtySequence;

    PagedNavigationFrontier(Path directory, int residentCostPages) {
        this.directory = directory;
        cacheMegabytes = Math.min(8, residentCostPages);
    }

    private void open() throws IOException {
        if (storage != null) return;
        storage = new NavigationScratchIndex(directory, cacheMegabytes);
        heap = storage.map("frontier");
        dirtyOrder = storage.map("dirty-order");
        dirtyMembers = storage.map("dirty-members");
        portals = storage.map("portal-dependencies");
    }

    long retainedUnits() { return storage == null ? 0 : storage.retainedUnits(); }

    Entry peek() { return heapSize == 0 ? null : entryAt(0); }

    void push(Entry entry) throws IOException {
        open();
        long index = heapSize;
        heapSize = Math.incrementExact(heapSize);
        while (index > 0) {
            long parent = (index - 1) / 2;
            var previous = entryAt(parent);
            if (entry.key().compareTo(previous.key()) >= 0) break;
            putEntry(index, previous);
            index = parent;
        }
        putEntry(index, entry);
        storage.changed();
    }

    void removeHead() {
        if (heapSize == 0) throw new IllegalStateException("Empty navigation frontier");
        var replacement = decode(heap.remove(number(--heapSize)));
        if (heapSize > 0) {
            long index = 0;
            while (index < heapSize / 2) {
                long child = index * 2 + 1;
                var next = entryAt(child);
                if (child + 1 < heapSize) {
                    var right = entryAt(child + 1);
                    if (next.key().compareTo(right.key()) > 0) {
                        child++;
                        next = right;
                    }
                }
                if (replacement.key().compareTo(next.key()) <= 0) break;
                putEntry(index, next);
                index = child;
            }
            putEntry(index, replacement);
        }
        storage.changed();
    }

    NavigationNodeRef firstDirty() {
        return dirtyOrder == null || dirtyOrder.isEmpty() ? null : readNode(ByteBuffer.wrap(dirtyOrder.get(dirtyOrder.firstKey())));
    }

    List<NavigationNodeRef> leadingDirty(int limit) {
        if (dirtyOrder == null || dirtyOrder.isEmpty()) return List.of();

        var nodes = new ArrayList<NavigationNodeRef>(limit);
        var keys = dirtyOrder.keyIterator(null);
        while (nodes.size() < limit && keys.hasNext())
            nodes.add(readNode(ByteBuffer.wrap(dirtyOrder.get(keys.next()))));
        return nodes;
    }

    void dirty(NavigationNodeRef ref) throws IOException {
        open();
        byte[] node = encodeNode(ref).array();
        if (dirtyMembers.putIfAbsent(refKey(ref), PRESENT) != null) return;
        dirtyOrder.put(number(dirtySequence), node);
        dirtySequence = Math.incrementExact(dirtySequence);
        storage.changed();
    }

    void removeDirty(NavigationNodeRef ref) {
        dirtyOrder.remove(dirtyOrder.firstKey());
        dirtyMembers.remove(refKey(ref));
        storage.changed();
    }

    void indexPortal(BlockPos portal, NavigationNodeRef ref) throws IOException {
        open();
        String key = number(portal.asLong()) + refKey(ref);
        if (portals.putIfAbsent(key, encodeNode(ref).array()) == null) storage.changed();
    }

    Dependency nextDependency(BlockPos portal, String after) {
        if (portals == null) return null;
        String prefix = number(portal.asLong());
        String key = portals.higherKey(after == null ? prefix : after);
        if (key == null || !key.startsWith(prefix)) return null;
        return new Dependency(key, readNode(ByteBuffer.wrap(portals.get(key))));
    }

    private Entry entryAt(long index) { return decode(heap.get(number(index))); }

    private void putEntry(long index, Entry entry) {
        byte[] bytes = ByteBuffer.allocate(NODE_BYTES + 2 * Double.BYTES + Long.BYTES)
            .put(encodeNode(entry.ref()).array()).putDouble(entry.key().estimate()).putDouble(entry.key().cost())
            .putLong(entry.version()).array();
        heap.put(number(index), bytes);
    }

    private static Entry decode(byte[] bytes) {
        var input = ByteBuffer.wrap(bytes);
        return new Entry(readNode(input), new NavigationPriority(input.getDouble(), input.getDouble()), input.getLong());
    }

    private static ByteBuffer encodeNode(NavigationNodeRef ref) {
        return ByteBuffer.allocate(NODE_BYTES).putLong(ref.page().value()).putLong(ref.shard()).putInt(ref.localId());
    }

    private static NavigationNodeRef readNode(ByteBuffer input) {
        return new NavigationNodeRef(new NavigationPageId(input.getLong()), input.getLong(), input.getInt());
    }

    private static String refKey(NavigationNodeRef ref) {
        return number(ref.page().value()) + number(ref.shard()) + number(ref.localId());
    }

    @Override public void close() throws IOException {
        if (storage != null) storage.close();
    }
}

package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.UUID;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;

final class PhysicalRouteSearchState implements AutoCloseable {
    record Label(double cost, NavigationNodeRef adjacent, long ordinal) {}
    record Pending(NavigationNodeRef ref, double cost, double priority) {}

    private static final int REF_BYTES = 2 * Long.BYTES + Integer.BYTES;
    private static final int LABEL_BYTES = 1 + Double.BYTES + REF_BYTES + Long.BYTES;
    private static final int ENTRY_BYTES = REF_BYTES + 2 * Double.BYTES;
    private static final int STEP_BYTES = REF_BYTES + Long.BYTES;
    private static final Comparator<Pending> ORDER = Comparator.comparingDouble(Pending::priority)
        .thenComparingDouble(Pending::cost).thenComparing(Pending::ref);

    private final CompilationNavigationPages pages;
    private final FileChannel labels;
    private final FileChannel frontier;
    private final ByteBuffer buffer = ByteBuffer.allocate(Math.max(LABEL_BYTES, ENTRY_BYTES));
    private long size;

    private PhysicalRouteSearchState(CompilationNavigationPages pages, FileChannel labels, FileChannel frontier) {
        this.pages = pages;
        this.labels = labels;
        this.frontier = frontier;
    }

    static PhysicalRouteSearchState open(CompilationNavigationPages pages, Path scratch) throws IOException {
        var labels = temporary(scratch);
        try {
            return new PhysicalRouteSearchState(pages, labels, temporary(scratch));
        } catch (IOException | RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(labels, failure);
            throw failure;
        }
    }

    @Override
    public void close() throws IOException {
        try (labels; frontier) {
            // Each file channel deletes its scratch file on close.
        }
    }

    static FileChannel temporary(Path directory) throws IOException {
        return FileChannel.open(directory.resolve("navigation-route-" + UUID.randomUUID() + ".tmp"),
            StandardOpenOption.CREATE_NEW, StandardOpenOption.READ, StandardOpenOption.WRITE, StandardOpenOption.DELETE_ON_CLOSE);
    }

    Label label(NavigationNodeRef ref) throws IOException {
        long position = labelOffset(ref);
        if (position >= labels.size()) return null;
        read(labels, position, LABEL_BYTES);
        if (buffer.get() == 0) return null;
        double cost = buffer.getDouble();
        long page = buffer.getLong();
        long shard = buffer.getLong();
        int node = buffer.getInt();
        long ordinal = buffer.getLong();
        return new Label(cost, page < 0 ? null : new NavigationNodeRef(new NavigationPageId(page), shard, node), ordinal);
    }

    void set(NavigationNodeRef ref, Label label) throws IOException {
        buffer.clear().put((byte) 1).putDouble(label.cost());
        if (label.adjacent() == null) buffer.putLong(-1).putLong(0).putInt(0);
        else putRef(label.adjacent());
        buffer.putLong(label.ordinal());
        write(labels, labelOffset(ref));
    }

    private long labelOffset(NavigationNodeRef ref) throws IOException {
        // The encoded page contains more bytes than nodes, so the sparse label ranges do not overlap.
        return Math.multiplyExact(Math.addExact(pages.offset(ref), ref.localId()), LABEL_BYTES);
    }

    void offer(Pending entry) throws IOException {
        long index = size++;
        while (index > 0) {
            long parent = (index - 1) / 2;
            var previous = entry(parent);
            if (ORDER.compare(previous, entry) <= 0) break;
            store(index, previous);
            index = parent;
        }
        store(index, entry);
    }

    Pending poll() throws IOException {
        if (size == 0) return null;
        var result = entry(0);
        var last = entry(--size);
        if (size == 0) return result;

        long index = 0;
        while (index < size / 2) {
            long child = index * 2 + 1;
            var next = entry(child);
            if (child + 1 < size) {
                var right = entry(child + 1);
                if (ORDER.compare(right, next) < 0) {
                    child++;
                    next = right;
                }
            }
            if (ORDER.compare(last, next) <= 0) break;
            store(index, next);
            index = child;
        }
        store(index, last);
        return result;
    }

    void spool(FileChannel reverse, long index, NavigationNodeRef from, long ordinal) throws IOException {
        buffer.clear();
        putRef(from);
        buffer.putLong(ordinal);
        write(reverse, Math.multiplyExact(index, STEP_BYTES));
    }

    PhysicalArcRef replay(FileChannel reverse, long index) throws IOException {
        read(reverse, Math.multiplyExact(index, STEP_BYTES), STEP_BYTES);
        return new PhysicalArcRef(readRef(), buffer.getLong());
    }

    private Pending entry(long index) throws IOException {
        read(frontier, Math.multiplyExact(index, ENTRY_BYTES), ENTRY_BYTES);
        return new Pending(readRef(), buffer.getDouble(), buffer.getDouble());
    }

    private void store(long index, Pending entry) throws IOException {
        buffer.clear();
        putRef(entry.ref());
        buffer.putDouble(entry.cost()).putDouble(entry.priority());
        write(frontier, Math.multiplyExact(index, ENTRY_BYTES));
    }

    private NavigationNodeRef readRef() {
        return new NavigationNodeRef(new NavigationPageId(buffer.getLong()), buffer.getLong(), buffer.getInt());
    }

    private void putRef(NavigationNodeRef ref) {
        buffer.putLong(ref.page().value()).putLong(ref.shard()).putInt(ref.localId());
    }

    private void read(FileChannel file, long position, int bytes) throws IOException {
        buffer.clear().limit(bytes);
        while (buffer.hasRemaining()) {
            if (file.read(buffer, position + buffer.position()) < 0) {
                throw new EOFException("Truncated physical route search state");
            }
        }
        buffer.flip();
    }

    private void write(FileChannel file, long position) throws IOException {
        buffer.flip();
        while (buffer.hasRemaining()) file.write(buffer, position + buffer.position());
    }
}

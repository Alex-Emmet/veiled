package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import org.h2.mvstore.MVMap;

final class PhysicalRouteSearchState implements AutoCloseable {
    record Label(double cost, NavigationNodeRef adjacent, long ordinal, int adjacentSection, long trace) {
        Label(double cost, NavigationNodeRef adjacent, long ordinal) { this(cost, adjacent, ordinal, 0, 0); }
    }
    record Pending(NavigationNodeRef ref, double cost, double priority, int section) {
        Pending(NavigationNodeRef ref, double cost, double priority) { this(ref, cost, priority, 0); }
    }
    record Poll(Pending current, boolean exhausted) {}
    record Relaxation(Pending pending, Label label) {}
    record RouteStep(PhysicalArcRef arc, int fromSection, int toSection, long trace) {}

    @FunctionalInterface
    interface ArcRelaxation {
        Relaxation forArc(NavigationPage.Arc arc, double cost, long ordinal);
    }

    @FunctionalInterface
    interface ArcRelaxations {
        void forArc(NavigationPage.Arc arc, double cost, long ordinal, Consumer<Relaxation> sink);
    }

    static final int BATCH = 64;

    private static final int REF_BYTES = 2 * Long.BYTES + Integer.BYTES;
    private static final int LABEL_BYTES = 1 + Double.BYTES + REF_BYTES + Long.BYTES;
    private static final int PRODUCT_LABEL_BYTES = LABEL_BYTES + Integer.BYTES + Long.BYTES;
    private static final int ENTRY_BYTES = REF_BYTES + 2 * Double.BYTES + Integer.BYTES;
    private static final int STEP_BYTES = REF_BYTES + Long.BYTES;
    private static final int AUTHORED_STEP_BYTES = STEP_BYTES + 2 * Integer.BYTES + Long.BYTES;
    private static final Comparator<Pending> ORDER = Comparator.comparingDouble(Pending::priority)
        .thenComparingDouble(Pending::cost).thenComparing(Pending::ref).thenComparingInt(Pending::section);

    private final CompilationNavigationPages pages;
    private final FileChannel labels;
    private final FileChannel frontier;
    private final NavigationScratchIndex product;
    private final MVMap<String, byte[]> productLabels;
    private final ByteBuffer buffer = ByteBuffer.allocate(Math.max(PRODUCT_LABEL_BYTES, Math.max(AUTHORED_STEP_BYTES, ENTRY_BYTES)));
    private long size;

    private PhysicalRouteSearchState(CompilationNavigationPages pages, FileChannel labels, FileChannel frontier,
            NavigationScratchIndex product, MVMap<String, byte[]> productLabels) {
        this.pages = pages;
        this.labels = labels;
        this.frontier = frontier;
        this.product = product;
        this.productLabels = productLabels;
    }

    static PhysicalRouteSearchState open(CompilationNavigationPages pages, Path scratch) throws IOException {
        return open(pages, scratch, null);
    }

    static PhysicalRouteSearchState open(CompilationNavigationPages pages, Path scratch, NavigationScratchIndex product)
            throws IOException {
        var productLabels = product == null ? null : product.map("labels");
        var labels = temporary(scratch);
        try {
            return new PhysicalRouteSearchState(pages, labels, temporary(scratch), product, productLabels);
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
        return label(ref, 0);
    }

    Label label(NavigationNodeRef ref, int section) throws IOException {
        if (productLabels == null) {
            long position = labelOffset(ref);
            if (position >= labels.size()) return null;
            read(labels, position, LABEL_BYTES);
        } else {
            var value = productLabels.get(productKey(ref, section));
            if (value == null) return null;
            buffer.clear().put(value).flip();
        }
        if (buffer.get() == 0) return null;
        double cost = buffer.getDouble();
        long page = buffer.getLong();
        long shard = buffer.getLong();
        int node = buffer.getInt();
        long ordinal = buffer.getLong();
        var adjacent = page < 0 ? null : new NavigationNodeRef(new NavigationPageId(page), shard, node);
        return productLabels == null ? new Label(cost, adjacent, ordinal)
            : new Label(cost, adjacent, ordinal, buffer.getInt(), buffer.getLong());
    }

    void set(NavigationNodeRef ref, Label label) throws IOException {
        set(ref, 0, label);
    }

    private void set(NavigationNodeRef ref, int section, Label label) throws IOException {
        buffer.clear().put((byte) 1).putDouble(label.cost());
        if (label.adjacent() == null) buffer.putLong(-1).putLong(0).putInt(0);
        else putRef(label.adjacent());
        buffer.putLong(label.ordinal());
        if (productLabels == null) {
            write(labels, labelOffset(ref));
        } else {
            buffer.putInt(label.adjacentSection()).putLong(label.trace()).flip();
            var value = new byte[PRODUCT_LABEL_BYTES];
            buffer.get(value);
            productLabels.put(productKey(ref, section), value);
            product.changed();
        }
    }

    private void relax(Relaxation next) throws IOException {
        var pending = next.pending();
        var previous = label(pending.ref(), pending.section());
        if (previous != null && previous.cost() <= pending.cost()) return;

        set(pending.ref(), pending.section(), next.label());
        offer(pending);
    }

    private static String productKey(NavigationNodeRef ref, int section) {
        return NavigationScratchIndex.number(ref.page().value()) + NavigationScratchIndex.number(ref.shard())
            + NavigationScratchIndex.number(ref.localId()) + NavigationScratchIndex.number(section);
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

    Pending pollCurrent(double maximumCost, Runnable checkpoint) throws IOException {
        Poll poll;
        do {
            poll = pollCurrent(maximumCost, Integer.MAX_VALUE, checkpoint);
        } while (poll.current() == null && !poll.exhausted());
        return poll.current();
    }

    private Poll pollCurrent(double maximumCost, int allowance, Runnable checkpoint) throws IOException {
        while (allowance-- > 0) {
            var current = poll();
            if (current == null || current.cost() > maximumCost) return new Poll(null, true);
            checkpoint.run();
            if (current.cost() == label(current.ref(), current.section()).cost()) return new Poll(current, false);
        }
        return new Poll(null, false);
    }

    void next(NavigationCompileSteps<?> work, Runnable checkpoint, NavigationCompileSteps.Result<Pending> settled,
            NavigationCompileSteps.Step exhausted) {
        work.io(() -> {
            var poll = pollCurrent(Double.POSITIVE_INFINITY, BATCH, checkpoint);
            if (poll.exhausted()) exhausted.run();
            else if (poll.current() == null) next(work, checkpoint, settled, exhausted);
            else settled.accept(poll.current());
        });
    }

    void relaxPage(NavigationCompileSteps<?> work, Pending current, long first, List<NavigationPage.Arc> arcs,
            Runnable checkpoint, ArcRelaxation candidate, NavigationCompileSteps.Step done) {
        relaxPage(work, current, first, arcs, checkpoint, (arc, cost, ordinal, sink) -> {
            var next = candidate.forArc(arc, cost, ordinal);
            if (next != null) sink.accept(next);
        }, done);
    }

    void relaxPage(NavigationCompileSteps<?> work, Pending current, long first, List<NavigationPage.Arc> arcs,
            Runnable checkpoint, ArcRelaxations candidates, NavigationCompileSteps.Step done) {
        work.cpu(() -> {
            var changes = new ArrayList<Relaxation>(arcs.size());
            long ordinal = first;
            for (var arc : arcs) {
                checkpoint.run();
                candidates.forArc(arc, current.cost() + arc.cost(), ordinal++, changes::add);
            }
            work.io(() -> {
                for (var next : changes) relax(next);
                done.run();
            });
        });
    }

    private Pending poll() throws IOException {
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

    void spoolAuthored(FileChannel reverse, long index, Label label, int section) throws IOException {
        buffer.clear();
        putRef(label.adjacent());
        buffer.putLong(label.ordinal()).putInt(label.adjacentSection()).putInt(section).putLong(label.trace());
        write(reverse, Math.multiplyExact(index, AUTHORED_STEP_BYTES));
    }

    RouteStep replayAuthored(FileChannel reverse, long index) throws IOException {
        read(reverse, Math.multiplyExact(index, AUTHORED_STEP_BYTES), AUTHORED_STEP_BYTES);
        var arc = new PhysicalArcRef(readRef(), buffer.getLong());
        return new RouteStep(arc, buffer.getInt(), buffer.getInt(), buffer.getLong());
    }

    private Pending entry(long index) throws IOException {
        read(frontier, Math.multiplyExact(index, ENTRY_BYTES), ENTRY_BYTES);
        return new Pending(readRef(), buffer.getDouble(), buffer.getDouble(), buffer.getInt());
    }

    private void store(long index, Pending entry) throws IOException {
        buffer.clear();
        putRef(entry.ref());
        buffer.putDouble(entry.cost()).putDouble(entry.priority()).putInt(entry.section());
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

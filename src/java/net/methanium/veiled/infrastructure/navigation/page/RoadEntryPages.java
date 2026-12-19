package net.methanium.veiled.infrastructure.navigation.page;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.minecraft.world.phys.Vec3;

final class RoadEntryPages implements AutoCloseable {
    private static final int ENTRY_BYTES = 80;
    private static final int POSITION_START = 2 * Long.BYTES + Integer.BYTES;
    private static final int POSITION_END = POSITION_START + 3 * Double.BYTES;

    @FunctionalInterface
    interface Visitor {
        void accept(RoadAssetKey key, RoadIndex.Page page) throws IOException;
    }

    private final SortedRoadRecords records;
    private final boolean exactOrigins;

    RoadEntryPages(Path scratch, boolean exactOrigins, Runnable checkpoint) throws IOException {
        this.exactOrigins = exactOrigins;
        records = new SortedRoadRecords(scratch, ENTRY_BYTES,
            exactOrigins ? RoadEntryPages::compareByPosition : Arrays::compareUnsigned, checkpoint);
    }

    private static int compareByPosition(byte[] left, byte[] right) {
        int page = Arrays.compareUnsigned(left, 0, Long.BYTES, right, 0, Long.BYTES);
        if (page != 0) return page;
        int position = Arrays.compareUnsigned(left, POSITION_START, POSITION_END, right, POSITION_START, POSITION_END);
        return position == 0 ? Arrays.compareUnsigned(left, right) : position;
    }

    void add(RoadIndex.Entry entry) throws IOException {
        var bytes = new ByteArrayOutputStream(ENTRY_BYTES);
        RoadPageCodec.writeEntry(new DataOutputStream(bytes), entry);
        records.add(bytes.toByteArray());
    }

    void visit(Visitor visitor) throws IOException {
        var bucket = new Bucket<NavigationPageId, RoadIndex.Entry>((coordinate, ordinal, entries, more) ->
            visitor.accept(new RoadAssetKey.Interior(coordinate, ordinal), new RoadIndex.Interior(entries, more)));
        var origins = exactOrigins ? new OriginRanges(visitor) : null;
        records.visit(bytes -> {
            var entry = RoadPageCodec.readEntry(new DataInputStream(new ByteArrayInputStream(bytes)));
            bucket.accept(entry.witness().page(), entry);
            if (origins != null) origins.accept(entry.position(), bucket.ordinal);
        });
        bucket.flush(false);
        if (origins != null) origins.flush();
    }

    private static final class OriginRanges {
        private final Visitor visitor;
        private Vec3 origin;
        private long first, last;

        OriginRanges(Visitor visitor) { this.visitor = visitor; }

        void accept(Vec3 position, long ordinal) throws IOException {
            if (!position.equals(origin)) {
                flush();
                origin = position;
                first = ordinal;
            }
            last = ordinal;
        }

        void flush() throws IOException {
            if (origin != null)
                visitor.accept(new RoadAssetKey.InteriorOrigin(origin), new RoadIndex.InteriorRange(first, last));
        }
    }

    @FunctionalInterface
    interface PageWriter<K, V> {
        void write(K key, long ordinal, List<V> values, boolean more) throws IOException;
    }

    static final class Bucket<K, V> {
        private final PageWriter<K, V> writer;
        private final ArrayList<V> entries = new ArrayList<>(RoadIndex.RECORDS_PER_PAGE);
        private K owner;
        private long ordinal;

        Bucket(PageWriter<K, V> writer) { this.writer = writer; }

        void accept(K key, V entry) throws IOException {
            if (!key.equals(owner)) {
                flush(false);
                owner = key;
                ordinal = 0;
            } else if (entries.size() == RoadIndex.RECORDS_PER_PAGE) {
                flush(true);
            }
            entries.add(entry);
        }

        void flush(boolean more) throws IOException {
            if (entries.isEmpty()) return;
            writer.write(owner, ordinal, entries, more);
            ordinal = Math.incrementExact(ordinal);
            entries.clear();
        }
    }

    @Override public void close() throws IOException { records.close(); }
}

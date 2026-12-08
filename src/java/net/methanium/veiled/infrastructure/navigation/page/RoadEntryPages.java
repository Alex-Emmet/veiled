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

final class RoadEntryPages implements AutoCloseable {
    private static final int ENTRY_BYTES = 80;

    @FunctionalInterface
    interface Visitor {
        void accept(RoadAssetKey.Interior key, RoadIndex.Interior page) throws IOException;
    }

    private final SortedRoadRecords records;

    RoadEntryPages(Path scratch, Runnable checkpoint) throws IOException {
        records = new SortedRoadRecords(scratch, ENTRY_BYTES, Arrays::compareUnsigned, checkpoint);
    }

    void add(RoadIndex.Entry entry) throws IOException {
        var bytes = new ByteArrayOutputStream(ENTRY_BYTES);
        RoadPageCodec.writeEntry(new DataOutputStream(bytes), entry);
        records.add(bytes.toByteArray());
    }

    void visit(Visitor visitor) throws IOException {
        var bucket = new Bucket<NavigationPageId, RoadIndex.Entry>((coordinate, ordinal, entries, more) ->
            visitor.accept(new RoadAssetKey.Interior(coordinate, ordinal), new RoadIndex.Interior(entries, more)));
        records.visit(bytes -> {
            var entry = RoadPageCodec.readEntry(new DataInputStream(new ByteArrayInputStream(bytes)));
            bucket.accept(entry.witness().page(), entry);
        });
        bucket.flush(false);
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

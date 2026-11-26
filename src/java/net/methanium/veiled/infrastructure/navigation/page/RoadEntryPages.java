package net.methanium.veiled.infrastructure.navigation.page;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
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
        var bucket = new Bucket(visitor);
        records.visit(bytes -> bucket.accept(RoadPageCodec.readEntry(new DataInputStream(new ByteArrayInputStream(bytes)))));
        bucket.flush(false);
    }

    private static final class Bucket {
        private final Visitor visitor;
        private final ArrayList<RoadIndex.Entry> entries = new ArrayList<>(RoadIndex.RECORDS_PER_PAGE);
        private NavigationPageId coordinate;
        private long ordinal;

        Bucket(Visitor visitor) { this.visitor = visitor; }

        void accept(RoadIndex.Entry entry) throws IOException {
            if (!entry.witness().page().equals(coordinate)) {
                flush(false);
                coordinate = entry.witness().page();
                ordinal = 0;
            } else if (entries.size() == RoadIndex.RECORDS_PER_PAGE) {
                flush(true);
            }
            entries.add(entry);
        }

        void flush(boolean more) throws IOException {
            if (entries.isEmpty()) return;
            visitor.accept(new RoadAssetKey.Interior(coordinate, ordinal++), new RoadIndex.Interior(entries, more));
            entries.clear();
        }
    }

    @Override public void close() throws IOException { records.close(); }
}

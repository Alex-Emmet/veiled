package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.minecraft.world.phys.Vec3;

final class RoadEntryOriginPages implements AutoCloseable {
    private static final int RECORD_BYTES = 5 * Long.BYTES;
    private final SortedRoadRecords records;

    @FunctionalInterface
    interface Visitor {
        void accept(RoadAssetKey.EntryOrigin key, RoadIndex.EntryOrigin page) throws IOException;
    }

    RoadEntryOriginPages(Path scratch, Runnable checkpoint) throws IOException {
        records = new SortedRoadRecords(scratch, RECORD_BYTES, Arrays::compareUnsigned, checkpoint);
    }

    void add(Vec3 origin, UUID binding) throws IOException {
        records.add(ByteBuffer.allocate(RECORD_BYTES).putDouble(origin.x).putDouble(origin.y).putDouble(origin.z)
            .putLong(binding.getMostSignificantBits()).putLong(binding.getLeastSignificantBits()).array());
    }

    void visit(Visitor visitor) throws IOException {
        var bucket = new RoadEntryPages.Bucket<Vec3, UUID>((origin, ordinal, bindings, more) ->
            visitor.accept(new RoadAssetKey.EntryOrigin(origin, ordinal), new RoadIndex.EntryOrigin(bindings, more)));
        records.visit(bytes -> {
            var record = ByteBuffer.wrap(bytes);
            var position = new Vec3(record.getDouble(), record.getDouble(), record.getDouble());
            bucket.accept(position, new UUID(record.getLong(), record.getLong()));
        });
        bucket.flush(false);
    }

    @Override public void close() throws IOException { records.close(); }
}

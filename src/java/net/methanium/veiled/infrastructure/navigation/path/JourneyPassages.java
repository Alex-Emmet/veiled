package net.methanium.veiled.infrastructure.navigation.path;

import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.minecraft.world.phys.Vec3;

final class JourneyPassages implements Closeable {
    private static final int RECORD_BYTES = Byte.BYTES + 4 * Long.BYTES + 7 * Double.BYTES + PassageOrigin.BYTES;

    private final ByteBuffer record = ByteBuffer.allocate(RECORD_BYTES);
    private final boolean reverse;
    private FileChannel file;
    private java.nio.file.Path path;
    private boolean retiring;
    private long size;

    JourneyPassages() { this(true); }

    JourneyPassages(boolean reverse) {
        this.reverse = reverse;
    }

    long size() { return size; }

    void append(PathPassage passage) throws IOException {
        if (retiring) throw new IOException("Navigation passages are retiring");
        if (file == null) open();
        record.clear();
        record.put((byte) ((passage.terminal() ? 1 : 0) | (passage.paged() ? 2 : 0)));
        record.putLong(passage.index()).putLong(passage.pieces()).putLong(passage.chunks()).putLong(passage.firstPiece());
        putPosition(passage.from());
        putPosition(passage.to());
        record.putDouble(passage.cost());
        PassageOrigin.write(record, passage.origin());
        file.position(Math.multiplyExact(size, RECORD_BYTES));
        record.flip();
        while (record.hasRemaining()) file.write(record);
        size = Math.incrementExact(size);
    }

    PathPassage get(long index) throws IOException {
        if (retiring) throw new IOException("Navigation passages are retiring");
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException(Long.toString(index));
        file.position(Math.multiplyExact(reverse ? size - 1L - index : index, RECORD_BYTES));
        record.clear();
        while (record.hasRemaining()) {
            if (file.read(record) < 0) throw new EOFException("Incomplete navigation passage record");
        }
        record.flip();
        int flags = record.get();
        long id = record.getLong();
        long pieces = record.getLong();
        long chunks = record.getLong();
        long firstPiece = record.getLong();
        var from = readPosition();
        var to = readPosition();
        double cost = record.getDouble();
        return new PathPassage((flags & 1) != 0, id, from, to, cost, pieces, chunks,
            (flags & 2) != 0, firstPiece, PassageOrigin.read(record, id));
    }

    Set<PathAssetKey> requestedGeometry(PathGraphAccess assets, long index, long chunk, Runnable checkpoint) throws IOException {
        var requests = new LinkedHashSet<PathAssetKey>();
        var passage = get(index);
        requests.add(passage.key(chunk));

        int remaining = RoadPages.REQUEST_BATCH_SIZE - 1;
        for (long ordinal = chunk + 1; remaining > 0; ordinal = passage.firstChunk()) {
            while (ordinal < passage.chunks() && remaining > 0) {
                RoadPages.requestIfMissing(assets, requests, passage.key(ordinal++), checkpoint);
                remaining--;
            }
            if (remaining == 0 || ++index == size) break;
            passage = get(index);
        }
        return Collections.unmodifiableSet(requests);
    }

    private void putPosition(Vec3 position) {
        record.putDouble(position.x).putDouble(position.y).putDouble(position.z);
    }

    private Vec3 readPosition() {
        return new Vec3(record.getDouble(), record.getDouble(), record.getDouble());
    }

    private void open() throws IOException {
        path = Files.createTempFile("veiled-navigation-journey-", ".tmp");
        try {
            file = FileChannel.open(path, READ, WRITE);
        } catch (IOException | RuntimeException failure) {
            retiring = true;
            ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(path), failure);
            throw new IOException("Could not open navigation passage scratch", failure);
        }
    }

    @Override public void close() throws IOException {
        retiring = true;
        if (file != null) {
            file.close();
            file = null;
        }
        if (path != null) {
            Files.deleteIfExists(path);
            path = null;
        }
        size = 0;
    }
}

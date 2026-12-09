package net.methanium.veiled.infrastructure.navigation.page;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.channels.Channels;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;

public final class ShardedArcSpool implements AutoCloseable {
    public record Slice<T>(List<T> entries, long nextOffset) {}

    private static final int WRITE_BATCH_BYTES = 32 * 1024;
    private static final int MAX_RECORD_BYTES = 1024;

    private final Path path;
    private final RandomAccessFile file;
    private final OutputStream fileOutput;
    private final ByteArrayOutputStream batch = new ByteArrayOutputStream(WRITE_BATCH_BYTES);
    private final DataOutputStream records = new DataOutputStream(batch);
    private final ByteArrayOutputStream record = new ByteArrayOutputStream(MAX_RECORD_BYTES);
    private final DataOutputStream recordOutput = new DataOutputStream(record);
    private final byte[] readBuffer = new byte[MAX_RECORD_BYTES];
    private long written;

    public ShardedArcSpool(Path staging) throws IOException {
        path = Files.createTempFile(staging, "navigation-arcs-", ".tmp");
        try {
            file = new RandomAccessFile(path.toFile(), "rw");
        } catch (IOException | RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(path), failure);
            throw failure;
        }
        fileOutput = Channels.newOutputStream(file.getChannel());
    }

    public long appendArc(long previous, NavigationPage.Arc arc) throws IOException {
        record.reset();
        recordOutput.writeLong(previous);
        ShardedNavigationPageCodec.writeRef(recordOutput, arc.target());
        NavigationPageCodec.writeArcGeometry(recordOutput, arc, true);
        return appendRecord();
    }

    public long appendPredecessor(long previous, NavigationNodeRef ref) throws IOException {
        record.reset();
        recordOutput.writeLong(previous);
        ShardedNavigationPageCodec.writeRef(recordOutput, ref);
        return appendRecord();
    }

    private long appendRecord() throws IOException {
        if (record.size() > MAX_RECORD_BYTES) throw new IOException("Physical adjacency spool record is too large");
        if (batch.size() + Short.BYTES + record.size() > WRITE_BATCH_BYTES) flushBatch();
        long offset = written + batch.size();
        records.writeShort(record.size());
        record.writeTo(batch);
        return offset;
    }

    private void flushBatch() throws IOException {
        if (batch.size() == 0) return;
        file.seek(written);
        batch.writeTo(fileOutput);
        written += batch.size();
        batch.reset();
    }

    public Slice<NavigationPage.Arc> arcs(long offset, int count, Runnable checkpoint) throws IOException {
        return read(offset, count, checkpoint,
            in -> NavigationPageCodec.readArcGeometry(in, ShardedNavigationPageCodec.readRef(in), true));
    }

    public Slice<NavigationNodeRef> predecessors(long offset, int count, Runnable checkpoint) throws IOException {
        return read(offset, count, checkpoint, ShardedNavigationPageCodec::readRef);
    }

    @FunctionalInterface
    private interface EntryReader<T> { T read(DataInputStream in) throws IOException; }

    private <T> Slice<T> read(long offset, int count, Runnable checkpoint, EntryReader<T> reader) throws IOException {
        if (count <= 0 || count > ShardedNavigationPage.ADJACENCY_PER_PAGE)
            throw new IllegalArgumentException("Arc spool read exceeds an adjacency page");
        flushBatch();
        var entries = new ArrayList<T>(count);
        for (int index = 0; index < count; index++) {
            checkpoint.run();
            file.seek(offset);
            int size = file.readUnsignedShort();
            if (size > readBuffer.length) throw new IOException("Invalid physical adjacency spool record size");
            file.readFully(readBuffer, 0, size);
            var input = new DataInputStream(new ByteArrayInputStream(readBuffer, 0, size));
            long previous = input.readLong();
            if (previous < -1 || previous >= offset) throw new IOException("Invalid physical adjacency spool link");
            entries.add(reader.read(input));
            if (input.read() != -1) throw new IOException("Unexpected bytes after a physical adjacency spool record");
            offset = previous;
        }
        return new Slice<>(entries, offset);
    }

    @Override public void close() throws IOException {
        ResourceCleanup.closeAndDelete(file, path);
    }
}

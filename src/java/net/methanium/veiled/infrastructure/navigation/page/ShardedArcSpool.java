package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.io.RandomAccessFile;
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

    private final Path path;
    private final RandomAccessFile file;

    public ShardedArcSpool(Path staging) throws IOException {
        path = Files.createTempFile(staging, "navigation-arcs-", ".tmp");
        try {
            file = new RandomAccessFile(path.toFile(), "rw");
        } catch (IOException | RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(path), failure);
            throw failure;
        }
    }

    public long appendArc(long previous, NavigationPage.Arc arc) throws IOException {
        long offset = file.getFilePointer();
        file.writeLong(previous);
        ShardedNavigationPageCodec.writeRef(file, arc.target());
        NavigationPageCodec.writeArcGeometry(file, arc, true);
        return offset;
    }

    public long appendPredecessor(long previous, NavigationNodeRef ref) throws IOException {
        long offset = file.getFilePointer();
        file.writeLong(previous);
        ShardedNavigationPageCodec.writeRef(file, ref);
        return offset;
    }

    public Slice<NavigationPage.Arc> arcs(long offset, int count, Runnable checkpoint) throws IOException {
        return read(offset, count, checkpoint,
            () -> NavigationPageCodec.readArcGeometry(file, ShardedNavigationPageCodec.readRef(file), true));
    }

    public Slice<NavigationNodeRef> predecessors(long offset, int count, Runnable checkpoint) throws IOException {
        return read(offset, count, checkpoint, () -> ShardedNavigationPageCodec.readRef(file));
    }

    @FunctionalInterface
    private interface EntryReader<T> { T read() throws IOException; }

    private <T> Slice<T> read(long offset, int count, Runnable checkpoint, EntryReader<T> reader) throws IOException {
        if (count <= 0 || count > ShardedNavigationPage.ADJACENCY_PER_PAGE)
            throw new IllegalArgumentException("Arc spool read exceeds an adjacency page");
        var entries = new ArrayList<T>(count);
        for (int index = 0; index < count; index++) {
            checkpoint.run();
            file.seek(offset);
            long previous = file.readLong();
            if (previous < -1 || previous >= offset) throw new IOException("Invalid physical adjacency spool link");
            entries.add(reader.read());
            offset = previous;
        }
        return new Slice<>(entries, offset);
    }

    @Override public void close() throws IOException {
        ResourceCleanup.closeAndDelete(file, path);
    }
}

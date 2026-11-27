package net.methanium.veiled.network.boundary;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.spatial.SpatialContextId;

public final class BoundaryAssetWriter {
    @FunctionalInterface
    public interface Sink {
        void write(String digest, byte[] bytes) throws IOException;
    }

    private final Sink sink;
    private final MessageDigest geometry = PackageHashes.sha256Digest();
    private final List<List<BoundaryAssetIndex.Entry>> levels = new ArrayList<>();
    private long pages;
    private boolean closed;

    public BoundaryAssetWriter(Sink sink) {
        this.sink = Objects.requireNonNull(sink);
    }

    public void append(byte[] page) throws IOException {
        if (closed) throw new IllegalStateException("Boundary writer is closed");
        if (page.length == 0 || page.length > BoundaryAssetIndex.PAGE_BYTES || pages == Long.MAX_VALUE)
            throw new IllegalArgumentException("Invalid boundary page");
        byte[] bytes = page.clone();
        String digest = PackageHashes.sha256(bytes);
        var entry = new BoundaryAssetIndex.Entry(pages, 1, bytes.length, digest);
        try {
            sink.write(digest, bytes);
            add(0, entry);
            geometry.update(ByteBuffer.allocate(Long.BYTES + Integer.BYTES).putLong(pages).putInt(bytes.length).array());
            geometry.update(HexFormat.of().parseHex(digest));
            pages++;
        } catch (IOException | RuntimeException failure) {
            closed = true;
            throw failure;
        }
    }

    private void add(int level, BoundaryAssetIndex.Entry entry) throws IOException {
        while (levels.size() <= level) levels.add(new ArrayList<>());
        var entries = levels.get(level);
        entries.add(entry);
        if (entries.size() == BoundaryAssetIndex.DIRECTORY_ENTRIES) {
            var parent = flush(level);
            add(level + 1, parent);
        }
    }

    private BoundaryAssetIndex.Entry flush(int level) throws IOException {
        var entries = levels.get(level);
        var first = entries.getFirst();
        var last = entries.getLast();
        byte[] bytes = new BoundaryAssetIndex.Directory(level == 0, entries).encode();
        String digest = PackageHashes.sha256(bytes);
        sink.write(digest, bytes);
        var parent = new BoundaryAssetIndex.Entry(first.first(), last.first() + last.count() - first.first(), bytes.length, digest);
        entries.clear();
        return parent;
    }

    public BoundaryAssetRoot finish(SpatialContextId context, long sequence, long revision) throws IOException {
        if (closed || pages == 0) throw new IllegalStateException("Boundary writer is closed or empty");
        closed = true;
        for (int level = 0; level < levels.size(); level++) {
            if (levels.get(level).isEmpty()) continue;
            boolean higher = false;
            for (int next = level + 1; next < levels.size(); next++) higher |= !levels.get(next).isEmpty();
            var entry = flush(level);
            if (higher) add(level + 1, entry);
            else return new BoundaryAssetRoot(context, sequence, revision, BoundaryAssetRoot.FORMAT,
                BoundaryGeometryContract.V2.compilerVersion(), HexFormat.of().formatHex(geometry.digest()), entry.digest(), pages);
        }
        throw new IllegalStateException("Missing boundary root");
    }
}

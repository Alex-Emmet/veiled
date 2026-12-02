package net.methanium.veiled.network.boundary;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.spatial.SpatialContextId;

public final class BoundaryAssetIndex {
    public static final int PAGE_BYTES = 12 * 1024;
    public static final int DIRECTORY_ENTRIES = 128;
    private static final int MAGIC = 0x42444933;
    private static final int ENTRY_BYTES = 2 * Long.BYTES + Integer.BYTES + 32;
    private static final int HEADER_BYTES = 2 * Integer.BYTES + 1;
    public static final int DIRECTORY_BYTES = HEADER_BYTES + DIRECTORY_ENTRIES * ENTRY_BYTES;

    public record Entry(long first, long count, int bytes, String digest) {
        public Entry {
            BoundaryAssetRoot.requireDigest(digest);
            if (first < 0 || count <= 0 || count > Long.MAX_VALUE - first || bytes <= 0 || bytes > PAGE_BYTES)
                throw new IllegalArgumentException("Invalid boundary directory entry");
        }
    }

    public record Directory(boolean leaves, List<Entry> entries) {
        public Directory {
            entries = List.copyOf(entries);
            if (entries.isEmpty() || entries.size() > DIRECTORY_ENTRIES)
                throw new IllegalArgumentException("Invalid boundary directory size");
            long next = entries.getFirst().first();
            for (var entry : entries) {
                if (entry.first() != next || leaves && entry.count() != 1)
                    throw new IllegalArgumentException("Invalid boundary directory range");
                if (!leaves && entry.bytes() > DIRECTORY_BYTES)
                    throw new IllegalArgumentException("Invalid boundary child directory size");
                next = Math.addExact(next, entry.count());
            }
        }

        public byte[] encode() {
            var buffer = ByteBuffer.allocate(HEADER_BYTES + entries.size() * ENTRY_BYTES);
            buffer.putInt(MAGIC).put((byte) (leaves ? 1 : 0)).putInt(entries.size());
            for (var entry : entries) {
                buffer.putLong(entry.first()).putLong(entry.count()).putInt(entry.bytes());
                buffer.put(java.util.HexFormat.of().parseHex(entry.digest()));
            }
            return buffer.array();
        }

        static Directory decode(byte[] bytes) {
            if (bytes.length < HEADER_BYTES || bytes.length > DIRECTORY_BYTES)
                throw new IllegalArgumentException("Invalid boundary directory length");
            var buffer = ByteBuffer.wrap(bytes);
            if (buffer.getInt() != MAGIC) throw new IllegalArgumentException("Invalid boundary directory format");
            byte kind = buffer.get();
            int count = buffer.getInt();
            if (kind < 0 || kind > 1 || count <= 0 || count > DIRECTORY_ENTRIES
                    || bytes.length != HEADER_BYTES + count * ENTRY_BYTES)
                throw new IllegalArgumentException("Invalid boundary directory header");
            var entries = new ArrayList<Entry>(count);
            for (int i = 0; i < count; i++) {
                long first = buffer.getLong();
                long pages = buffer.getLong();
                int length = buffer.getInt();
                byte[] digest = new byte[32];
                buffer.get(digest);
                entries.add(new Entry(first, pages, length, java.util.HexFormat.of().formatHex(digest)));
            }
            return new Directory(kind == 1, entries);
        }
    }

    @FunctionalInterface
    public interface Source {
        // Returns null while unavailable and never reads more than the supplied bound.
        byte[] read(BoundaryAssetRoot root, String digest, int maximumBytes) throws IOException;
    }

    private final BoundaryAssetRoot root;
    private final Source source;
    private final long allowance;
    private final LinkedHashMap<String, byte[]> resident = new LinkedHashMap<>(16, 0.75f, true);
    private long residentBytes;

    public BoundaryAssetIndex(BoundaryAssetRoot root, Source source, long allowance) {
        this.root = Objects.requireNonNull(root);
        this.source = Objects.requireNonNull(source);
        if (allowance < PAGE_BYTES) throw new IllegalArgumentException("Boundary residency must hold one page");
        this.allowance = allowance;
    }

    public BoundaryAssetRoot root() { return root; }
    public long residentBytes() { return residentBytes; }

    public byte[] page(SpatialContextId context, long sequence, long revision, long ordinal) throws IOException {
        if (!root.contextId().equals(context) || root.contextSequence() != sequence || root.boundaryRevision() != revision)
            throw new IllegalArgumentException("Boundary context ownership mismatch");
        if (ordinal < 0 || ordinal >= root.pageCount()) throw new IllegalArgumentException("Invalid boundary page ordinal");
        long first = 0;
        long count = root.pageCount();
        String digest = root.directoryDigest();
        int expectedBytes = 0;
        for (int depth = 0; depth < Long.SIZE; depth++) {
            byte[] bytes = load(digest, DIRECTORY_BYTES, expectedBytes);
            if (bytes == null) return null;
            var directory = Directory.decode(bytes);
            var entries = directory.entries();
            var last = entries.getLast();
            if (entries.getFirst().first() != first || last.first() + last.count() != first + count)
                throw new IllegalArgumentException("Boundary directory coverage mismatch");
            Entry selected = null;
            for (var entry : entries) {
                if (ordinal >= entry.first() && ordinal - entry.first() < entry.count()) {
                    selected = entry;
                    break;
                }
            }
            if (selected == null) throw new IllegalArgumentException("Missing boundary directory range");
            if (directory.leaves()) {
                byte[] page = load(selected.digest(), selected.bytes(), selected.bytes());
                return page == null ? null : page.clone();
            }
            first = selected.first();
            count = selected.count();
            digest = selected.digest();
            expectedBytes = selected.bytes();
        }
        throw new IllegalArgumentException("Boundary directory exceeds maximum depth");
    }

    private byte[] load(String digest, int maximum, int expected) throws IOException {
        byte[] bytes = resident.get(digest);
        if (bytes == null) {
            bytes = source.read(root, digest, maximum);
            if (bytes == null) return null;
            if (bytes.length == 0 || bytes.length > maximum || expected != 0 && bytes.length != expected)
                throw new IllegalArgumentException("Invalid boundary asset length");
            bytes = bytes.clone();
            if (!PackageHashes.sha256(bytes).equals(digest)) throw new IllegalArgumentException("Boundary asset digest mismatch");
            while (residentBytes + bytes.length > allowance) {
                var iterator = resident.entrySet().iterator();
                residentBytes -= iterator.next().getValue().length;
                iterator.remove();
            }
            resident.put(digest, bytes);
            residentBytes += bytes.length;
        }
        if (bytes.length > maximum || expected != 0 && bytes.length != expected)
            throw new IllegalArgumentException("Conflicting boundary asset length");
        return bytes;
    }

    public void evict() {
        resident.clear();
        residentBytes = 0;
    }
}

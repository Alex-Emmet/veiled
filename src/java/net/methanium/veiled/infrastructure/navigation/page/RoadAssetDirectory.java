package net.methanium.veiled.infrastructure.navigation.page;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HexFormat;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKeyCodec;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;

final class RoadAssetDirectory {
    private static final int HASH_BYTES = 32;
    private static final int KEY_BYTES = RoadAssetKeyCodec.BYTES;
    private static final int REF_BYTES = ShardedNavigationDirectory.REF_BYTES;
    private static final int LEAF_BYTES = KEY_BYTES + REF_BYTES;
    private static final int BRANCH_BYTES = KEY_BYTES + 2 * REF_BYTES;
    private static final int MAX_DEPTH = Long.SIZE;
    static final int ROOT_BYTES = 2 * Long.BYTES + HASH_BYTES + REF_BYTES;
    static final int MAX_TRANSFER_BYTES = 1 + MAX_DEPTH * BRANCH_BYTES + RoadPageCodec.MAX_BYTES;

    record Root(long length, long count, String pathDigest, ShardedNavigationDirectory.Ref directory) {}
    record Proof(byte[] payload, RoadAssetKey successor) {}
    private record Tree(long count, byte[] maximum, ShardedNavigationDirectory.Ref ref) {}
    private record Leaf(byte[] key, ShardedNavigationDirectory.Ref payload) {}
    private record Extent(byte[] minimum, byte[] maximum, long start, long count) {}

    private RoadAssetDirectory() {}

    static final class Writer implements AutoCloseable {
        private final FileChannel file;
        private final SortedRoadRecords descriptors;
        private final Runnable checkpoint;
        private final ArrayDeque<Tree> pending = new ArrayDeque<>();
        private byte[] previous;
        private long count;

        Writer(FileChannel file, Path scratch, Runnable checkpoint) throws IOException {
            this.file = file;
            this.checkpoint = checkpoint;
            descriptors = new SortedRoadRecords(scratch, LEAF_BYTES, RoadAssetDirectory::compareKeys, checkpoint);
        }

        ShardedNavigationDirectory.Ref add(RoadAssetKey key, byte[] payload) throws IOException {
            checkpoint.run();
            if (payload.length == 0 || payload.length > RoadPageCodec.MAX_BYTES) throw invalid("Invalid road asset payload length");
            var ref = ShardedNavigationDirectory.appendBytes(file, payload, checkpoint);
            var leaf = ByteBuffer.allocate(LEAF_BYTES).put(RoadAssetKeyCodec.encode(key));
            ShardedNavigationDirectory.writeRef(leaf, ref);
            descriptors.add(leaf.array());
            count = Math.incrementExact(count);
            return ref;
        }

        void finish(String digest) throws IOException {
            descriptors.visit(this::appendLeaf);
            var root = pending.pollLast();
            if (root != null) {
                while (!pending.isEmpty()) root = join(pending.removeLast(), root);
            }
            var footer = ByteBuffer.allocate(ROOT_BYTES).putLong(Math.addExact(file.position(), ROOT_BYTES))
                .putLong(count).put(HexFormat.of().parseHex(digest));
            if (root != null) ShardedNavigationDirectory.writeRef(footer, root.ref());
            PagedNavigationFile.writeFully(file, footer.position(0));
        }

        private void appendLeaf(byte[] leaf) throws IOException {
            var key = Arrays.copyOf(leaf, KEY_BYTES);
            if (previous != null && compareKeys(previous, key) >= 0) throw invalid("Duplicate or unordered road asset key");
            previous = key;
            var tree = new Tree(1, key, ShardedNavigationDirectory.appendBytes(file, leaf, checkpoint));
            while (!pending.isEmpty() && pending.getLast().count() == tree.count()) tree = join(pending.removeLast(), tree);
            pending.addLast(tree);
        }

        private Tree join(Tree left, Tree right) throws IOException {
            var branch = ByteBuffer.allocate(BRANCH_BYTES).put(left.maximum());
            ShardedNavigationDirectory.writeRef(branch, left.ref());
            ShardedNavigationDirectory.writeRef(branch, right.ref());
            return new Tree(Math.addExact(left.count(), right.count()), right.maximum(),
                ShardedNavigationDirectory.appendBytes(file, branch.array(), checkpoint));
        }

        @Override public void close() throws IOException { descriptors.close(); }
    }

    static Root root(ByteBuffer data, long start, long fileLength) throws IOException {
        long length = data.getLong(), count = data.getLong();
        var digest = new byte[HASH_BYTES];
        data.get(digest);
        if (length != fileLength || length < start || length - start < ROOT_BYTES
                || count < 0 || count > (length - start - ROOT_BYTES) / LEAF_BYTES)
            throw invalid("Invalid road index root");
        long ceiling = length - ROOT_BYTES;
        ShardedNavigationDirectory.Ref root = null;
        if (count == 0) {
            if (start != ceiling) throw invalid("Unexpected empty road payload extent");
            while (data.hasRemaining()) if (data.get() != 0) throw invalid("Unexpected empty road directory");
        } else {
            root = reference(data, start, ceiling);
            if (root.length() != ceiling - root.offset()) throw invalid("Invalid road directory extent");
        }
        return new Root(length, count, HexFormat.of().formatHex(digest), root);
    }

    @FunctionalInterface
    private interface RecordReader {
        byte[] read(ShardedNavigationDirectory.Ref ref) throws IOException;
    }

    static byte[] transfer(FileChannel file, Root root, long start, RoadAssetKey key, Runnable checkpoint) throws IOException {
        var proof = new ByteArrayOutputStream();
        proof.write(1);
        read(root, start, key, ref -> {
            var bytes = ShardedNavigationDirectory.authenticated(file, ref, checkpoint);
            proof.writeBytes(bytes);
            return bytes;
        });
        return proof.toByteArray();
    }

    static Proof receive(Root root, long start, RoadAssetKey key, byte[] transfer, Runnable checkpoint) throws IOException {
        if (transfer.length == 0 || transfer.length > MAX_TRANSFER_BYTES) throw invalid("Invalid road index transfer extent");
        var proof = new ByteArrayInputStream(transfer);
        if (proof.read() != 1) throw invalid("Invalid road index proof version");
        var result = read(root, start, key, ref -> {
            var bytes = proof.readNBytes(ref.length());
            return ShardedNavigationDirectory.authenticated(bytes, ref, checkpoint);
        });
        if (proof.available() != 0) throw invalid("Trailing road proof data");
        return result;
    }

    static final class Reader {
        private final Root root;
        private final long start;
        private final Runnable checkpoint;
        private final RecordReader records;

        Reader(FileChannel file, Root root, long start, Runnable checkpoint) {
            this.root = root;
            this.start = start;
            this.checkpoint = checkpoint;
            records = ref -> ShardedNavigationDirectory.authenticated(file, ref, checkpoint);
        }

        byte[] read(RoadAssetKey key) throws IOException {
            return lookup(key).payload();
        }

        Proof lookup(RoadAssetKey key) throws IOException {
            return RoadAssetDirectory.read(root, start, key, records);
        }

        @FunctionalInterface
        interface Visitor {
            void accept(RoadAssetKey key, byte[] payload) throws IOException;
        }

        void visitRoutes(Path scratch, int format, PagedNavigationFile.RouteVisitor visitor) throws IOException {
            visit(scratch, key -> key instanceof RoadAssetKey.Outgoing || key instanceof RoadAssetKey.Approach, (key, bytes) -> {
                switch (RoadPageCodec.decode(key, bytes, format, checkpoint)) {
                    case RoadIndex.Outgoing outgoing -> {
                        for (var route : outgoing.routes()) visitor.accept(route);
                    }
                    case RoadIndex.Approach approach -> visitor.accept(approach.route());
                    default -> throw new InvalidNavigationArtifactException("Invalid compiled route preview");
                }
            });
        }

        void visit(Path scratch, Visitor visitor) throws IOException {
            visit(scratch, ignored -> true, visitor);
        }

        void visit(Path scratch, java.util.function.Predicate<RoadAssetKey> include, Visitor visitor) throws IOException {
            if (root.directory() == null) return;
            try (var extents = new SortedRoadRecords(scratch, Long.BYTES + Integer.BYTES,
                    Arrays::compareUnsigned, checkpoint)) {
                var extent = visit(root.directory(), 0, extents, include, visitor);
                if (extent.count() != root.count()) throw invalid("Wrong road index asset count");
                var position = ByteBuffer.allocate(Long.BYTES).putLong(start);
                extents.visit(record -> {
                    var ref = ByteBuffer.wrap(record);
                    long offset = ref.getLong();
                    if (position.getLong(0) != offset) throw invalid("Missing or overlapping road payload extent");
                    position.putLong(0, Math.addExact(offset, ref.getInt()));
                });
                if (position.getLong(0) != extent.start()) throw invalid("Unreferenced bytes before road index directory");
            }
        }

        private Extent visit(ShardedNavigationDirectory.Ref ref, int depth, SortedRoadRecords extents,
                java.util.function.Predicate<RoadAssetKey> include, Visitor visitor)
                throws IOException {
            if (depth >= MAX_DEPTH) throw invalid("Road index directory exceeds maximum depth");
            var data = directoryRecord(ref, records);
            var key = key(data);
            if (ref.length() == LEAF_BYTES) {
                var leaf = leaf(key, data, start, ref.offset());
                var payload = leaf.payload();
                extents.add(ByteBuffer.allocate(Long.BYTES + Integer.BYTES).putLong(payload.offset()).putInt(payload.length()).array());
                var decoded = decodeKey(key);
                if (include.test(decoded)) visitor.accept(decoded, records.read(payload));
                return new Extent(key, key, ref.offset(), 1);
            }

            var left = reference(data, start, ref.offset());
            var right = reference(data, start, ref.offset());
            var lower = visit(left, depth + 1, extents, include, visitor);
            var upper = visit(right, depth + 1, extents, include, visitor);
            if (compareKeys(key, lower.maximum()) != 0 || compareKeys(key, upper.minimum()) >= 0
                    || left.length() != upper.start() - left.offset() || right.length() != ref.offset() - right.offset())
                throw invalid("Invalid road directory order or extent");
            return new Extent(lower.minimum(), upper.maximum(), lower.start(), Math.addExact(lower.count(), upper.count()));
        }
    }

    private static Proof read(Root root, long start, RoadAssetKey search, RecordReader records) throws IOException {
        var wanted = RoadAssetKeyCodec.encode(search);
        var ref = root.directory();
        for (int depth = 0; ref != null && depth < MAX_DEPTH; depth++) {
            var data = directoryRecord(ref, records);
            var key = key(data);
            int order = compareKeys(wanted, key);
            if (ref.length() == LEAF_BYTES) {
                var leaf = leaf(key, data, start, ref.offset());
                return order == 0 ? new Proof(records.read(leaf.payload()), null)
                    : new Proof(null, order < 0 ? decodeKey(key) : null);
            }
            var left = reference(data, start, ref.offset());
            var right = reference(data, start, ref.offset());
            ref = order <= 0 ? left : right;
        }
        if (ref != null) throw invalid("Road index directory exceeds maximum depth");
        return new Proof(null, null);
    }

    private static Leaf leaf(byte[] key, ByteBuffer data, long start, long end) throws IOException {
        var ref = reference(data, start, end);
        if (ref.length() > RoadPageCodec.MAX_BYTES) throw invalid("Oversized road payload reference");
        return new Leaf(key, ref);
    }

    private static ByteBuffer directoryRecord(ShardedNavigationDirectory.Ref ref, RecordReader records) throws IOException {
        if (ref.length() != LEAF_BYTES && ref.length() != BRANCH_BYTES) throw invalid("Invalid road directory record size");
        return ByteBuffer.wrap(records.read(ref));
    }

    private static ShardedNavigationDirectory.Ref reference(ByteBuffer data, long start, long ceiling) throws IOException {
        var ref = ShardedNavigationDirectory.readRef(data, ceiling);
        if (ref.offset() < start) throw invalid("Road index reference outside its section");
        return ref;
    }

    private static byte[] key(ByteBuffer data) {
        var key = new byte[KEY_BYTES];
        data.get(key);
        return key;
    }

    private static RoadAssetKey decodeKey(byte[] bytes) throws IOException {
        try {
            return RoadAssetKeyCodec.decode(bytes);
        } catch (IllegalArgumentException malformed) {
            throw new InvalidNavigationArtifactException("Invalid road index key", malformed);
        }
    }

    private static int compareKeys(byte[] first, byte[] second) {
        return Arrays.compareUnsigned(first, 0, KEY_BYTES, second, 0, KEY_BYTES);
    }

    private static InvalidNavigationArtifactException invalid(String message) { return new InvalidNavigationArtifactException(message); }
}

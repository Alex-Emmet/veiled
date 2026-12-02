package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;

final class ShardedNavigationDirectory {
    private static final int HASH_BYTES = 32;
    static final int REF_BYTES = Long.BYTES + Integer.BYTES + HASH_BYTES;
    private static final int LEAF_BYTES = 1 + ShardedNavigationPageCodec.KEY_BYTES + REF_BYTES;
    private static final int BRANCH_BYTES = 1 + ShardedNavigationPageCodec.KEY_BYTES + 2 * REF_BYTES;
    private static final int MAX_DEPTH = Long.SIZE;
    private static final int BATCH_VERSION = 2;
    private static final int BATCH_HEADER_BYTES = 1 + 2 * Integer.BYTES;
    private static final int RECORD_HEADER_BYTES = Long.BYTES + Integer.BYTES;
    static final int MAX_TRANSFER_BYTES = 1 + MAX_DEPTH * BRANCH_BYTES + ShardedNavigationPageCodec.MAX_BYTES;

    record Ref(long offset, int length, String digest) {}
    record Transfer(byte[] payload, ShardedNavigationPage.Key successor) {}
    record BatchPage(ShardedNavigationPage.Key key, byte[] payload) {}
    private record BatchRecord(Ref reference, byte[] bytes) {}

    private record Tree(long count, ShardedNavigationPage.Key maximum, Ref ref) {}
    private sealed interface Entry {}
    private record Leaf(ShardedNavigationPage.Key key, Ref payload) implements Entry {}
    private record Branch(ShardedNavigationPage.Key split, Ref left, Ref right) implements Entry {}
    private record Extent(long start, ShardedNavigationPage.Key maximum) {}

    @FunctionalInterface
    interface Visitor {
        void visit(ShardedNavigationPage.Key key, Ref payload) throws IOException;
    }

    @FunctionalInterface
    private interface RecordReader {
        byte[] read(Ref reference) throws IOException;
    }

    @FunctionalInterface
    private interface EntryReader {
        Entry read(Ref reference) throws IOException;
    }

    static final class Writer {
        private final FileChannel file;
        private final Runnable checkpoint;
        private final ArrayDeque<Tree> pending = new ArrayDeque<>();

        Writer(FileChannel file, Runnable checkpoint) {
            this.file = file;
            this.checkpoint = checkpoint;
        }

        void append(ShardedNavigationPage.Key key, Ref payload) throws IOException {
            var leaf = ByteBuffer.allocate(LEAF_BYTES).put((byte) 1);
            ShardedNavigationPageCodec.writeKey(leaf, key);
            writeRef(leaf, payload);
            var tree = new Tree(1, key, appendBytes(file, leaf.array(), checkpoint));
            while (!pending.isEmpty() && pending.getLast().count() == tree.count()) {
                tree = join(pending.removeLast(), tree);
            }
            pending.addLast(tree);
        }

        Ref finish() throws IOException {
            if (pending.isEmpty()) return null;
            var tree = pending.removeLast();
            while (!pending.isEmpty()) tree = join(pending.removeLast(), tree);
            return tree.ref();
        }

        private Tree join(Tree left, Tree right) throws IOException {
            var branch = ByteBuffer.allocate(BRANCH_BYTES).put((byte) 2);
            ShardedNavigationPageCodec.writeKey(branch, left.maximum());
            writeRef(branch, left.ref());
            writeRef(branch, right.ref());
            return new Tree(Math.addExact(left.count(), right.count()), right.maximum(),
                appendBytes(file, branch.array(), checkpoint));
        }
    }

    private ShardedNavigationDirectory() {}

    static Ref find(FileChannel file, Ref root, ShardedNavigationPage.Key key, Runnable checkpoint) throws IOException {
        var leaf = ceilingLeaf(file, root, key, checkpoint);
        return leaf != null && leaf.key().equals(key) ? leaf.payload() : null;
    }

    static ShardedNavigationPage.Key atOrAfter(FileChannel file, Ref root, ShardedNavigationPage.Key key, Runnable checkpoint)
            throws IOException {
        var leaf = ceilingLeaf(file, root, key, checkpoint);
        return leaf == null ? null : leaf.key();
    }

    static Transfer lookup(FileChannel file, Ref root, ShardedNavigationPage.Key key, Runnable checkpoint) throws IOException {
        var leaf = ceilingLeaf(file, root, key, checkpoint);
        if (leaf == null) return new Transfer(null, null);
        return key.equals(leaf.key()) ? new Transfer(authenticated(file, leaf.payload(), checkpoint), null)
            : new Transfer(null, leaf.key());
    }

    private static Leaf ceilingLeaf(FileChannel file, Ref root, ShardedNavigationPage.Key key, Runnable checkpoint)
            throws IOException {
        var leaf = seek(root, key, ref -> read(file, ref, checkpoint));
        return leaf != null && leaf.key().compareTo(key) >= 0 ? leaf : null;
    }

    static byte[] transfer(FileChannel file, Ref root, ShardedNavigationPage.Key key, Runnable checkpoint)
            throws IOException {
        var out = new ByteArrayOutputStream();
        out.write(1);
        var leaf = seek(root, key, ref -> {
            var bytes = authenticated(file, ref, checkpoint);
            out.writeBytes(bytes);
            return decode(ref, bytes);
        });
        if (leaf != null && key.equals(leaf.key())) out.writeBytes(authenticated(file, leaf.payload(), checkpoint));
        return out.toByteArray();
    }

    static Transfer receive(Ref root, ShardedNavigationPage.Key key, byte[] transfer, Runnable checkpoint)
            throws IOException {
        if (transfer.length > MAX_TRANSFER_BYTES) throw invalid("Physical page transfer exceeds its bound");
        var input = new ByteArrayInputStream(transfer);
        if (input.read() != 1) throw invalid("Invalid physical page transfer version");
        var leaf = seek(root, key, ref -> decode(ref, authenticated(input, ref, checkpoint)));
        int order = leaf == null ? 1 : key.compareTo(leaf.key());
        var payload = order == 0 ? authenticated(input, leaf.payload(), checkpoint) : null;
        if (input.available() != 0) throw invalid("Trailing bytes in physical page transfer");
        return new Transfer(payload, order < 0 ? leaf.key() : null);
    }

    static ShardedNavigationFile.EncodedPages transferBatch(FileChannel file, Ref root, ShardedNavigationPage.Key required,
            Iterable<ShardedNavigationPage.Key> neighbors, int budget, Runnable checkpoint) throws IOException {
        var proof = new BatchProof(file, root, Math.min(budget, MAX_TRANSFER_BYTES), checkpoint);
        if (!proof.add(required)) return null;
        for (var key : neighbors) {
            checkpoint.run();
            if (!proof.add(key)) break;
        }
        return proof.keys.size() < 2 ? null : new ShardedNavigationFile.EncodedPages(proof.encode(), List.copyOf(proof.keys));
    }

    static ShardedNavigationFile.EncodedPages transferRequested(FileChannel file, Ref root,
            List<ShardedNavigationPage.Key> requested, int budget, Runnable checkpoint) throws IOException {
        return transferBatch(file, root, requested.getFirst(), requested.subList(1, requested.size()), budget, checkpoint);
    }

    private static final class BatchProof {
        final FileChannel file;
        final Ref root;
        final int budget;
        final Runnable checkpoint;
        final Map<Long, BatchRecord> records = new LinkedHashMap<>();
        final Map<Ref, Entry> entries = new HashMap<>();
        final List<ShardedNavigationPage.Key> keys = new ArrayList<>();
        int bytes = BATCH_HEADER_BYTES;

        BatchProof(FileChannel file, Ref root, int budget, Runnable checkpoint) {
            this.file = file;
            this.root = root;
            this.budget = budget;
            this.checkpoint = checkpoint;
        }

        boolean add(ShardedNavigationPage.Key key) throws IOException {
            var next = new LinkedHashMap<Long, BatchRecord>();
            var leaf = seek(root, key, ref -> cachedEntry(entries, ref, item -> record(item, next)));
            if (leaf == null || !key.equals(leaf.key())) return false;
            long size = (long) bytes + ShardedNavigationPageCodec.KEY_BYTES + RECORD_HEADER_BYTES + leaf.payload().length();
            for (var item : next.values()) size += RECORD_HEADER_BYTES + item.bytes().length;
            if (size > budget) return false;

            record(leaf.payload(), next);
            records.putAll(next);
            keys.add(key);
            bytes = Math.toIntExact(size);
            return true;
        }

        private byte[] record(Ref ref, Map<Long, BatchRecord> next) throws IOException {
            var cached = records.get(ref.offset());
            if (cached == null) cached = next.get(ref.offset());
            if (cached != null) return cached.reference().equals(ref)
                ? cached.bytes() : authenticated(cached.bytes(), ref, checkpoint);
            var bytes = authenticated(file, ref, checkpoint);
            next.put(ref.offset(), new BatchRecord(ref, bytes));
            return bytes;
        }

        byte[] encode() throws IOException {
            var bytes = new ByteArrayOutputStream(this.bytes);
            try (var output = new DataOutputStream(bytes)) {
                output.writeByte(BATCH_VERSION);
                output.writeInt(keys.size());
                output.writeInt(records.size());
                var address = ByteBuffer.allocate(ShardedNavigationPageCodec.KEY_BYTES);
                for (var key : keys) {
                    address.clear();
                    ShardedNavigationPageCodec.writeKey(address, key);
                    output.write(address.array());
                }
                for (var entry : records.entrySet()) {
                    output.writeLong(entry.getKey());
                    output.writeInt(entry.getValue().bytes().length);
                    output.write(entry.getValue().bytes());
                }
            }
            return bytes.toByteArray();
        }
    }

    static boolean batched(byte[] transfer) { return transfer.length != 0 && transfer[0] == BATCH_VERSION; }

    static List<BatchPage> receiveBatch(Ref root, ShardedNavigationPage.Key required, byte[] transfer, Runnable checkpoint)
            throws IOException {
        return receiveBatch(root, required, null, transfer, checkpoint);
    }

    static List<BatchPage> receiveBatch(Ref root, ShardedNavigationPage.Key required,
            List<ShardedNavigationPage.Key> requested, byte[] transfer, Runnable checkpoint) throws IOException {
        if (transfer.length < BATCH_HEADER_BYTES || transfer.length > MAX_TRANSFER_BYTES || !batched(transfer))
            throw invalid("Invalid physical batch length or version");
        try (var input = new DataInputStream(new ByteArrayInputStream(transfer))) {
            input.skipNBytes(1);
            int keyCount = input.readInt();
            int recordCount = input.readInt();
            if (keyCount < 2 || keyCount > 2 * ShardedNavigationPage.NODES_PER_SHARD
                    || recordCount < keyCount || keyCount * ShardedNavigationPageCodec.KEY_BYTES > input.available())
                throw invalid("Invalid physical batch counts");
            var keys = readBatchKeys(required, requested, input, keyCount);
            var records = readBatchRecords(input, recordCount, checkpoint);
            var used = new HashMap<Long, Ref>();
            var entries = new HashMap<Ref, Entry>();
            var pages = new ArrayList<BatchPage>(keyCount);
            RecordReader proof = ref -> {
                var bytes = records.get(ref.offset());
                if (bytes == null) throw invalid("Missing record in physical page batch");
                var verified = used.putIfAbsent(ref.offset(), ref);
                return ref.equals(verified) ? bytes : authenticated(bytes, ref, checkpoint);
            };
            for (var key : keys) {
                checkpoint.run();
                var leaf = seek(root, key, ref -> cachedEntry(entries, ref, proof));
                if (leaf == null || !key.equals(leaf.key())) throw invalid("Physical batch does not contain its advertised page");
                pages.add(new BatchPage(key, proof.read(leaf.payload())));
            }
            if (used.size() != records.size()) throw invalid("Unused records in physical page batch");
            return pages;
        } catch (IllegalArgumentException malformed) {
            throw new InvalidNavigationArtifactException("Invalid physical page batch", malformed);
        }
    }

    private static List<ShardedNavigationPage.Key> readBatchKeys(ShardedNavigationPage.Key required,
            List<ShardedNavigationPage.Key> requested, DataInputStream input, int count) throws IOException {
        var keys = new java.util.LinkedHashSet<ShardedNavigationPage.Key>();
        var anchor = requested == null ? required : ShardedNavigationFile.localityAnchor(requested);
        for (int i = 0; i < count; i++) {
            var key = ShardedNavigationPageCodec.readKey(ByteBuffer.wrap(input.readNBytes(ShardedNavigationPageCodec.KEY_BYTES)));
            key.requirePhysical();
            boolean nearby = anchor != null && key.coordinate().equals(anchor.coordinate()) && key.shard() == anchor.shard()
                && key.kind() != ShardedNavigationPage.Kind.NODES && key.firstOrdinal() == 0;
            boolean allowed = requested != null ? requested.contains(key) || nearby : nearby;
            if (!allowed || !keys.add(key) || i == 0 && !required.equals(key))
                throw invalid("Physical batch keys do not match their request");
        }
        return List.copyOf(keys);
    }

    private static Map<Long, byte[]> readBatchRecords(DataInputStream input, int count, Runnable checkpoint) throws IOException {
        if (count > input.available() / RECORD_HEADER_BYTES) throw invalid("Invalid physical batch record count");
        var records = new HashMap<Long, byte[]>();
        for (int i = 0; i < count; i++) {
            checkpoint.run();
            long offset = input.readLong();
            int length = input.readInt();
            if (length <= 0 || length > input.available() || records.putIfAbsent(offset, input.readNBytes(length)) != null)
                throw invalid("Invalid physical batch record");
        }
        if (input.available() != 0) throw invalid("Trailing bytes in physical page batch");
        return records;
    }

    private static Entry cachedEntry(Map<Ref, Entry> entries, Ref ref, RecordReader reader) throws IOException {
        var entry = entries.get(ref);
        if (entry == null) {
            entry = decode(ref, reader.read(ref));
            entries.put(ref, entry);
        }
        return entry;
    }

    private static Leaf seek(Ref root, ShardedNavigationPage.Key key, EntryReader reader) throws IOException {
        var cursor = root;
        for (int depth = 0; cursor != null && depth < MAX_DEPTH; depth++) {
            checkRecordLength(cursor);
            switch (reader.read(cursor)) {
                case Leaf leaf -> { return leaf; }
                case Branch(var split, var left, var right) -> cursor = key.compareTo(split) <= 0 ? left : right;
            }
        }
        if (cursor != null) throw invalid("Physical page directory exceeds maximum depth");
        return null;
    }

    static void visit(FileChannel file, Ref root, Visitor visitor, Runnable checkpoint) throws IOException {
        if (root != null && visit(file, root, visitor, checkpoint, 0).start() != ShardedNavigationFile.HEADER_BYTES)
            throw invalid("Unreferenced bytes before physical directory");
    }

    private static Extent visit(FileChannel file, Ref ref, Visitor visitor, Runnable checkpoint,
            int depth) throws IOException {
        if (depth == MAX_DEPTH) throw invalid("Physical page directory exceeds maximum depth");
        return switch (read(file, ref, checkpoint)) {
            case Leaf(var key, var payload) -> {
                if (payload.length() != ref.offset() - payload.offset()) throw invalid("Unreferenced bytes after physical payload");
                visitor.visit(key, payload);
                yield new Extent(payload.offset(), key);
            }
            case Branch(var split, var left, var right) -> {
                var lower = visit(file, left, visitor, checkpoint, depth + 1);
                var upper = visit(file, right, visitor, checkpoint, depth + 1);
                if (!split.equals(lower.maximum()) || left.length() != upper.start() - left.offset()
                        || right.length() != ref.offset() - right.offset())
                    throw invalid("Physical page directory split or extent is incorrect");
                yield new Extent(lower.start(), upper.maximum());
            }
        };
    }

    private static Entry read(FileChannel file, Ref ref, Runnable checkpoint) throws IOException {
        checkRecordLength(ref);
        return decode(ref, authenticated(file, ref, checkpoint));
    }

    private static void checkRecordLength(Ref ref) throws IOException {
        if (ref.length() != LEAF_BYTES && ref.length() != BRANCH_BYTES) throw invalid("Invalid physical directory node length");
    }

    private static Entry decode(Ref ref, byte[] bytes) throws IOException {
        var data = ByteBuffer.wrap(bytes);
        int type = data.get();
        try {
            var key = ShardedNavigationPageCodec.readKey(data);
            if (type == 1 && ref.length() == LEAF_BYTES) {
                var payload = readRef(data, ref.offset());
                if (payload.length() < ShardedNavigationPageCodec.MIN_BYTES
                        || payload.length() > ShardedNavigationPageCodec.MAX_BYTES)
                    throw invalid("Invalid physical payload size");
                return new Leaf(key, payload);
            }
            if (type == 2 && ref.length() == BRANCH_BYTES) {
                var left = readRef(data, ref.offset());
                return new Branch(key, left, readRef(data, ref.offset()));
            }
            throw invalid("Invalid physical directory node type");
        } catch (IllegalArgumentException failure) {
            throw new InvalidNavigationArtifactException("Invalid physical directory record", failure);
        }
    }

    static Ref appendBytes(FileChannel file, byte[] bytes, Runnable checkpoint) throws IOException {
        var ref = new Ref(file.position(), bytes.length, NavigationBytes.contentHash(bytes, checkpoint));
        PagedNavigationFile.writeFully(file, ByteBuffer.wrap(bytes));
        return ref;
    }

    static byte[] authenticated(FileChannel file, Ref ref, Runnable checkpoint) throws IOException {
        var bytes = PagedNavigationFile.readFully(file, ref.offset(), ref.length(), checkpoint);
        return authenticated(bytes, ref, checkpoint);
    }

    private static byte[] authenticated(ByteArrayInputStream input, Ref ref, Runnable checkpoint) throws IOException {
        return authenticated(input.readNBytes(ref.length()), ref, checkpoint);
    }

    static byte[] authenticated(byte[] bytes, Ref ref, Runnable checkpoint) throws IOException {
        if (bytes.length != ref.length() || !NavigationBytes.contentHash(bytes, checkpoint).equals(ref.digest()))
            throw invalid("Physical page checksum differs from its directory");
        return bytes;
    }

    static void writeRef(ByteBuffer out, Ref ref) {
        out.putLong(ref.offset()).putInt(ref.length()).put(HexFormat.of().parseHex(ref.digest()));
    }

    static Ref readRef(ByteBuffer in, long before) throws IOException {
        long offset = in.getLong();
        int length = in.getInt();
        var digest = new byte[HASH_BYTES];
        in.get(digest);
        if (offset < ShardedNavigationFile.HEADER_BYTES || offset > before || length <= 0 || length > before - offset)
            throw invalid("Physical page is outside its recorded extent");
        return new Ref(offset, length, HexFormat.of().formatHex(digest));
    }

    private static InvalidNavigationArtifactException invalid(String reason) { return new InvalidNavigationArtifactException(reason); }
}

package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.AbstractSet;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Set;

public final class ChunkMembershipSnapshot extends AbstractSet<Long> {
    static final ChunkMembershipSnapshot EMPTY = new ChunkMembershipSnapshot(null);

    private record Node(Node zero, Node one, long key, int size) {}

    private final Node root;

    private ChunkMembershipSnapshot(Node root) {
        this.root = root;
    }

    public static Set<Long> retain(Set<Long> chunks) {
        return chunks instanceof ChunkMembershipSnapshot ? chunks : Set.copyOf(chunks);
    }

    ChunkMembershipSnapshot with(long key, boolean present) {
        if ((partitionIdentity(key) != null) == present) return this;
        return replace(key, present);
    }

    ChunkMembershipSnapshot replace(long key, boolean present) {
        var updated = update(root, key, present, 63);
        return updated == root ? this : new ChunkMembershipSnapshot(updated);
    }

    private static Node update(Node node, long key, boolean present, int bit) {
        if (bit < 0) {
            if (!present) return null;
            return new Node(null, null, key, 1);
        }

        Node zero = node == null ? null : node.zero();
        Node one = node == null ? null : node.one();
        if ((key & (1L << bit)) == 0) zero = update(zero, key, present, bit - 1);
        else one = update(one, key, present, bit - 1);
        if (node != null && node.zero() == zero && node.one() == one) return node;
        int size = (zero == null ? 0 : zero.size()) + (one == null ? 0 : one.size());
        return size == 0 ? null : new Node(zero, one, 0, size);
    }

    public Object partitionIdentity(long key) {
        Node node = root;
        for (int bit = 63; bit >= 0 && node != null; bit--)
            node = (key & (1L << bit)) == 0 ? node.zero() : node.one();
        return node;
    }

    @Override
    public int size() { return root == null ? 0 : root.size(); }

    @Override
    public boolean contains(Object value) {
        return value instanceof Long key && partitionIdentity(key) != null;
    }

    @Override
    public Iterator<Long> iterator() {
        return new Iterator<>() {
            private final ArrayDeque<Node> pending = new ArrayDeque<>();
            { if (root != null) pending.push(root); }

            @Override
            public boolean hasNext() { return !pending.isEmpty(); }

            @Override
            public Long next() {
                while (!pending.isEmpty()) {
                    var node = pending.pop();
                    if (node.zero() == null && node.one() == null) return node.key();
                    if (node.one() != null) pending.push(node.one());
                    if (node.zero() != null) pending.push(node.zero());
                }
                throw new NoSuchElementException();
            }
        };
    }
}

package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.Objects;

public final class PortalStateSnapshot {
    static final PortalStateSnapshot EMPTY = new PortalStateSnapshot(null, 0);

    private record Node(long key, PortalRuntimeState value, Node left, Node right, int height, int size) {
        Node(long key, PortalRuntimeState value, Node left, Node right) {
            this(key, value, left, right, 1 + Math.max(heightOf(left), heightOf(right)), 1 + sizeOf(left) + sizeOf(right));
        }

        int balance() { return heightOf(left) - heightOf(right); }
    }

    private final Node root;
    private final long revision;

    private PortalStateSnapshot(Node root, long revision) {
        this.root = root;
        this.revision = revision;
    }

    public long revision() { return revision; }
    public int size() { return sizeOf(root); }

    public PortalRuntimeState stateAt(long key) {
        for (var node = root; node != null;) {
            if (key == node.key()) return node.value();
            node = key < node.key() ? node.left() : node.right();
        }
        return PortalRuntimeState.invalid();
    }

    PortalStateSnapshot withState(long key, PortalRuntimeState value) {
        var updated = update(root, key, value.valid() ? value : null);
        return updated == root ? this : new PortalStateSnapshot(updated, revision);
    }

    PortalStateSnapshot atRevision(long revision) {
        return this.revision == revision ? this : new PortalStateSnapshot(root, revision);
    }

    private static Node update(Node node, long key, PortalRuntimeState value) {
        if (node == null) return value == null ? null : new Node(key, value, null, null);
        if (key == node.key()) {
            if (Objects.equals(value, node.value())) return node;
            if (value != null) return new Node(key, value, node.left(), node.right());
            if (node.left() == null) return node.right();
            if (node.right() == null) return node.left();

            var next = node.right();
            while (next.left() != null) next = next.left();
            return balance(new Node(next.key(), next.value(), node.left(), update(node.right(), next.key(), null)));
        }

        var left = node.left();
        var right = node.right();
        if (key < node.key()) left = update(left, key, value);
        else right = update(right, key, value);
        if (left == node.left() && right == node.right()) return node;
        return balance(new Node(node.key(), node.value(), left, right));
    }

    private static Node balance(Node node) {
        if (node.balance() > 1) {
            if (node.left().balance() < 0)
                node = new Node(node.key(), node.value(), rotateLeft(node.left()), node.right());
            return rotateRight(node);
        }
        if (node.balance() < -1) {
            if (node.right().balance() > 0)
                node = new Node(node.key(), node.value(), node.left(), rotateRight(node.right()));
            return rotateLeft(node);
        }
        return node;
    }

    private static Node rotateLeft(Node node) {
        var parent = node.right();
        var moved = new Node(node.key(), node.value(), node.left(), parent.left());
        return new Node(parent.key(), parent.value(), moved, parent.right());
    }

    private static Node rotateRight(Node node) {
        var parent = node.left();
        var moved = new Node(node.key(), node.value(), parent.right(), node.right());
        return new Node(parent.key(), parent.value(), parent.left(), moved);
    }

    private static int heightOf(Node node) { return node == null ? 0 : node.height(); }
    private static int sizeOf(Node node) { return node == null ? 0 : node.size(); }
}

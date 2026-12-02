package net.methanium.veiled.network.history;

record HistoryIndex<K extends Comparable<K>, T>(K key, T value, HistoryIndex<K, T> left,
        HistoryIndex<K, T> right, int size, int height) {
    private HistoryIndex(K key, T value, HistoryIndex<K, T> left, HistoryIndex<K, T> right) {
        this(key, value, left, right, Math.addExact(1, Math.addExact(size(left), size(right))),
            Math.max(height(left), height(right)) + 1);
    }

    static int size(HistoryIndex<?, ?> node) { return node == null ? 0 : node.size; }
    private static int height(HistoryIndex<?, ?> node) { return node == null ? 0 : node.height; }

    static <K extends Comparable<K>, T> T find(HistoryIndex<K, T> node, K key) {
        while (node != null) {
            int comparison = key.compareTo(node.key);
            if (comparison == 0) return node.value;
            node = comparison < 0 ? node.left : node.right;
        }
        return null;
    }

    T ordinal(int index) {
        int preceding = size(left);
        if (index == preceding) return value;
        return index < preceding ? left.ordinal(index) : right.ordinal(index - preceding - 1);
    }

    static <K extends Comparable<K>, T> HistoryIndex<K, T> put(HistoryIndex<K, T> node, K key, T value) {
        if (node == null) return new HistoryIndex<>(key, value, null, null);
        int comparison = key.compareTo(node.key);
        if (comparison == 0) return new HistoryIndex<>(key, value, node.left, node.right);
        if (comparison < 0) return balanced(node.key, node.value, put(node.left, key, value), node.right);
        return balanced(node.key, node.value, node.left, put(node.right, key, value));
    }

    static <K extends Comparable<K>, T> HistoryIndex<K, T> remove(HistoryIndex<K, T> node, K key) {
        if (node == null) return null;
        int comparison = key.compareTo(node.key);
        if (comparison < 0) return balanced(node.key, node.value, remove(node.left, key), node.right);
        if (comparison > 0) return balanced(node.key, node.value, node.left, remove(node.right, key));
        if (node.left == null) return node.right;
        if (node.right == null) return node.left;
        var next = node.right;
        while (next.left != null) next = next.left;
        return balanced(next.key, next.value, node.left, remove(node.right, next.key));
    }

    private static <K extends Comparable<K>, T> HistoryIndex<K, T> balanced(K key, T value,
            HistoryIndex<K, T> left, HistoryIndex<K, T> right) {
        if (height(left) > height(right) + 1) {
            if (height(left.right) > height(left.left)) {
                var middle = left.right;
                return new HistoryIndex<>(middle.key, middle.value,
                    new HistoryIndex<>(left.key, left.value, left.left, middle.left),
                    new HistoryIndex<>(key, value, middle.right, right));
            }
            return new HistoryIndex<>(left.key, left.value, left.left,
                new HistoryIndex<>(key, value, left.right, right));
        }
        if (height(right) > height(left) + 1) {
            if (height(right.left) > height(right.right)) {
                var middle = right.left;
                return new HistoryIndex<>(middle.key, middle.value,
                    new HistoryIndex<>(key, value, left, middle.left),
                    new HistoryIndex<>(right.key, right.value, middle.right, right.right));
            }
            return new HistoryIndex<>(right.key, right.value, new HistoryIndex<>(key, value, left, right.left), right.right);
        }
        return new HistoryIndex<>(key, value, left, right);
    }
}

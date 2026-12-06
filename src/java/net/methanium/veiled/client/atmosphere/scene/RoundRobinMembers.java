package net.methanium.veiled.client.atmosphere.scene;

import java.util.IdentityHashMap;

final class RoundRobinMembers<T> {
    private static final class Node<T> {
        private final T value;
        private Node<T> previous;
        private Node<T> next;

        private Node(T value) {
            this.value = value;
        }
    }

    private final IdentityHashMap<T, Node<T>> members = new IdentityHashMap<>();
    private Node<T> cursor;

    int size() {
        return members.size();
    }

    void add(T value) {
        if (members.containsKey(value)) return;

        var node = new Node<>(value);
        if (cursor == null) {
            node.previous = node;
            node.next = node;
            cursor = node;
        } else {
            node.previous = cursor.previous;
            node.next = cursor;
            cursor.previous.next = node;
            cursor.previous = node;
        }
        members.put(value, node);
    }

    void remove(T value) {
        var node = members.remove(value);
        if (node == null) return;

        if (node.next == node) {
            cursor = null;
        } else {
            node.previous.next = node.next;
            node.next.previous = node.previous;
            if (cursor == node) cursor = node.next;
        }
    }

    T next() {
        if (cursor == null) return null;

        T value = cursor.value;
        cursor = cursor.next;
        return value;
    }

    void clear() {
        members.clear();
        cursor = null;
    }
}

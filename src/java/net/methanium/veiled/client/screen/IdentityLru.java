package net.methanium.veiled.client.screen;

import java.util.IdentityHashMap;
import java.util.Objects;

final class IdentityLru<K, V> {
    static final class Entry<K, V> {
        final K key;
        V value;
        long touched;
        Entry<K, V> previous, next;
        Entry(K key, V value, long touched) { this.key = key; this.value = value; this.touched = touched; }
    }

    private final IdentityHashMap<K, Entry<K, V>> index = new IdentityHashMap<>();
    private Entry<K, V> first, last;

    V get(K key, long now) {
        var entry = index.get(key);
        if (entry == null) return null;
        touch(entry, now);
        return entry.value;
    }

    void put(K key, V value, long now) {
        Objects.requireNonNull(key);
        Objects.requireNonNull(value);
        var entry = index.get(key);
        if (entry != null) { entry.value = value; touch(entry, now); return; }
        entry = new Entry<>(key, value, now);
        index.put(key, entry);
        append(entry);
    }

    V remove(K key) {
        var entry = index.remove(key);
        if (entry == null) return null;
        unlink(entry);
        return entry.value;
    }

    Entry<K, V> oldest() { return first; }
    int size() { return index.size(); }

    private void touch(Entry<K, V> entry, long now) {
        entry.touched = now;
        if (entry != last) { unlink(entry); append(entry); }
    }

    private void append(Entry<K, V> entry) {
        entry.previous = last;
        entry.next = null;
        if (last == null) first = entry; else last.next = entry;
        last = entry;
    }

    private void unlink(Entry<K, V> entry) {
        if (entry.previous == null) first = entry.next; else entry.previous.next = entry.next;
        if (entry.next == null) last = entry.previous; else entry.next.previous = entry.previous;
        entry.previous = entry.next = null;
    }
}

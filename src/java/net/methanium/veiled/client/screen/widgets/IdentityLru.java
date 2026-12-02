package net.methanium.veiled.client.screen.widgets;

import java.util.IdentityHashMap;
import java.util.Objects;

public final class IdentityLru<K, V> {
    public static final class Entry<K, V> {
        private final K key;
        private V value;
        private long touched;
        private Entry<K, V> previous, next;
        public K key() { return key; }
        public long touched() { return touched; }
        Entry(K key, V value, long touched) { this.key = key; this.value = value; this.touched = touched; }
    }

    public IdentityLru() {}

    private final IdentityHashMap<K, Entry<K, V>> index = new IdentityHashMap<>();
    private Entry<K, V> first, last;

    public V get(K key, long now) {
        var entry = index.get(key);
        if (entry == null) return null;
        touch(entry, now);
        return entry.value;
    }

    public void put(K key, V value, long now) {
        Objects.requireNonNull(key);
        Objects.requireNonNull(value);
        var entry = index.get(key);
        if (entry != null) { entry.value = value; touch(entry, now); return; }
        entry = new Entry<>(key, value, now);
        index.put(key, entry);
        append(entry);
    }

    public V remove(K key) {
        var entry = index.remove(key);
        if (entry == null) return null;
        unlink(entry);
        return entry.value;
    }

    public Entry<K, V> oldest() { return first; }
    public int size() { return index.size(); }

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

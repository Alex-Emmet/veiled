package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;

import java.util.*;

final class LetterInboxLedger<K, V> {
    record Input<V>(V semantic, boolean trackUnread, boolean announce) {
        Input { Objects.requireNonNull(semantic); }
    }
    record Version<K>(K key, long revision) {}
    record Changes<K>(Set<K> changed, Set<K> removed) {
        Changes { changed = Set.copyOf(changed); removed = Set.copyOf(removed); }
    }
    record State(long revision, long readRevision, long notifiedRevision) {
        boolean unread() { return readRevision < revision; }
    }
    private static final class Entry<V> {
        Input<V> input;
        long revision, readRevision, notifiedRevision;
        boolean pending;
        Entry(Input<V> input, long revision) { this.input = input; this.revision = revision; }
    }
    private final Map<K, Entry<V>> entries = new LinkedHashMap<>();
    private long sequence;
    private boolean hydrated;

    void clear() { entries.clear(); sequence = 0; hydrated = false; }
    Changes<K> installBaseline(Map<K, Input<V>> incoming) {
        if (hydrated) throw new IllegalStateException("Baseline already installed");
        var changes = replace(incoming, false);
        hydrated = true;
        return changes;
    }
    Changes<K> supplementBaseline(Map<K, Input<V>> incoming) {
        if (!hydrated) throw new IllegalStateException("Baseline is missing");
        return replace(incoming, false);
    }
    Changes<K> applyLive(Map<K, Input<V>> incoming) {
        if (!hydrated) throw new IllegalStateException("Baseline is missing");
        return replace(incoming, true);
    }
    private Changes<K> replace(Map<K, Input<V>> incoming, boolean live) {
        Objects.requireNonNull(incoming);
        var removed = new HashSet<>(entries.keySet());
        removed.removeAll(incoming.keySet());
        removed.forEach(entries::remove);
        var changed = new HashSet<K>();
        incoming.forEach((key, input) -> {
            Objects.requireNonNull(key);
            Objects.requireNonNull(input);
            var entry = entries.get(key);
            if (entry != null && Objects.equals(entry.input.semantic(), input.semantic())) {
                entry.input = input;
                if (!input.trackUnread()) entry.readRevision = entry.revision;
                if (!input.announce()) { entry.pending = false; entry.notifiedRevision = entry.revision; }
                return;
            }
            long revision = ++sequence;
            if (entry == null) { entry = new Entry<>(input, revision); entries.put(key, entry); }
            else { entry.input = input; entry.revision = revision; }
            if (!input.trackUnread()) entry.readRevision = revision;
            entry.pending = live && input.announce();
            if (!entry.pending) entry.notifiedRevision = revision;
            changed.add(key);
        });
        return new Changes<>(changed, removed);
    }
    State state(K key) {
        var entry = entries.get(key);
        return entry == null ? null : new State(entry.revision, entry.readRevision, entry.notifiedRevision);
    }
    void markRead(K key, long displayedRevision) {
        var entry = entries.get(key);
        if (entry != null && entry.revision == displayedRevision) entry.readRevision = displayedRevision;
    }
    List<Version<K>> drainReady(Map<K, Long> readableRevisions) {
        var ready = new ArrayList<Version<K>>();
        entries.forEach((key, entry) -> {
            if (!entry.pending || !Objects.equals(readableRevisions.get(key), entry.revision)) return;
            entry.pending = false;
            entry.notifiedRevision = entry.revision;
            ready.add(new Version<>(key, entry.revision));
        });
        return List.copyOf(ready);
    }
}

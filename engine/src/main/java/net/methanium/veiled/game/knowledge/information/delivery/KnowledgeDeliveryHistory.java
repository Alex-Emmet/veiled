package net.methanium.veiled.game.knowledge.information.delivery;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

public final class KnowledgeDeliveryHistory {
    public record Row(long id, long createdAt, Long retiredAt, KnowledgeEntry value) {
        public boolean visibleAt(long revision) {
            return createdAt <= revision && (retiredAt == null || revision < retiredAt);
        }
    }

    public record Change(long revision, long addedId, KnowledgeEntry added, Long removedId) {}

    public record EndpointChange(long revision, Row added, Long removedId) {}

    private final NavigableMap<Long, Row> rows = new TreeMap<>();
    private final LinkedHashMap<Long, KnowledgeEntry> current = new LinkedHashMap<>();
    private final NavigableMap<Long, Change> changes = new TreeMap<>();
    private final NavigableMap<Long, Long> retirements = new TreeMap<>();
    private Long currentSpy;
    private long revision;
    private long oldestBaselineRevision;
    private long oldestChangeRevision;

    void add(KnowledgeEntry entry) {
        Objects.requireNonNull(entry);
        long next = Math.incrementExact(revision);
        boolean spy = "spy_grimoire".equals(entry.source());
        Long removed = spy ? currentSpy : null;
        if (removed != null) {
            Row previous = rows.get(removed);
            rows.put(removed, new Row(previous.id(), previous.createdAt(), next, previous.value()));
            current.remove(removed);
            retirements.put(next, removed);
        }
        rows.put(next, new Row(next, next, null, entry));
        current.put(next, entry);
        changes.put(next, new Change(next, next, entry, removed));
        if (spy) currentSpy = next;
        revision = next;
    }

    public long revision() {
        return revision;
    }

    public long oldestBaselineRevision() {
        return oldestBaselineRevision;
    }

    public long oldestChangeRevision() {
        return oldestChangeRevision;
    }

    List<KnowledgeEntry> currentEntries() {
        return List.copyOf(current.values());
    }

    public Row nextRowAfter(long entryId, long throughRevision) {
        requireRetained(throughRevision, oldestBaselineRevision);
        var next = rows.higherEntry(entryId);
        return next == null || next.getKey() > throughRevision ? null : next.getValue();
    }

    public Change nextChangeAfter(long fromRevision, long throughRevision) {
        requireRetained(fromRevision, oldestChangeRevision);
        requireRetained(throughRevision, fromRevision);
        var next = changes.higherEntry(fromRevision);
        return next == null || next.getKey() > throughRevision ? null : next.getValue();
    }

    public EndpointChange nextEndpointChangeAfter(long basis, long afterRevision, long throughRevision) {
        requireRetained(basis, oldestBaselineRevision);
        requireRetained(afterRevision, basis);
        var change = nextChangeAfter(afterRevision, throughRevision);
        if (change == null) return null;
        var added = rows.get(change.addedId());
        var removed = change.removedId() == null ? null : rows.get(change.removedId());
        return new EndpointChange(change.revision(),
            added != null && added.visibleAt(throughRevision) ? added : null,
            removed != null && removed.visibleAt(basis) ? removed.id() : null);
    }

    // The caller supplies the oldest revision still needed by a baseline or transition.
    public void pruneRetiredThrough(long oldestRequiredRevision) {
        requireRetained(oldestRequiredRevision, oldestBaselineRevision);
        var expired = retirements.headMap(oldestRequiredRevision, true);
        expired.values().forEach(rows::remove);
        expired.clear();
        oldestBaselineRevision = oldestRequiredRevision;
    }

    public void pruneChangesThrough(long oldestRequiredRevision) {
        requireRetained(oldestRequiredRevision, oldestChangeRevision);
        changes.headMap(oldestRequiredRevision, true).clear();
        oldestChangeRevision = oldestRequiredRevision;
    }

    private void requireRetained(long requested, long oldest) {
        if (requested < oldest || requested > revision) {
            throw new IllegalArgumentException("Knowledge revision is outside the retained range");
        }
    }
}

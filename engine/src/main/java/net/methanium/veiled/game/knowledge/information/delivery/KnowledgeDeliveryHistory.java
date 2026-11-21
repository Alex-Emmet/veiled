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
    private final NavigableMap<Long, Integer> retainedBaselines = new TreeMap<>();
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

    public final class ReadLease implements AutoCloseable {
        private final long capturedRevision;
        private boolean closed;

        private ReadLease(long capturedRevision) {
            this.capturedRevision = capturedRevision;
        }

        public long revision() {
            return capturedRevision;
        }

        public Row nextRowAfter(long entryId) {
            if (closed) throw new IllegalStateException("Closed knowledge read lease");
            return KnowledgeDeliveryHistory.this.nextRowAfter(entryId, capturedRevision);
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            retainedBaselines.compute(capturedRevision, (ignored, count) -> count == 1 ? null : count - 1);
        }
    }

    // Keeps the current baseline readable until the lease closes; rows are not copied.
    public ReadLease retainBaseline() {
        retainedBaselines.merge(revision, 1, Math::addExact);
        return new ReadLease(revision);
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
        long retainedThrough = retainedBaselines.isEmpty()
            ? oldestRequiredRevision
            : Math.min(oldestRequiredRevision, retainedBaselines.firstKey());
        var expired = retirements.headMap(retainedThrough, true);
        expired.values().forEach(rows::remove);
        expired.clear();
        oldestBaselineRevision = retainedThrough;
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

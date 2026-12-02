package net.methanium.veiled.spatial;

import java.util.Objects;
import java.util.Optional;
import net.methanium.veiled.spatial.SpatialContextCursor.Acceptance;

// Absent means unknown for the context; an accepted empty snapshot means explicitly unrestricted.
public final class BoundaryCursor {
    private BoundaryUpdate current;

    // Read-only; commit separately after the update's geometry compiled.
    public Acceptance classify(SpatialContextCursor context, BoundaryUpdate next) {
        Objects.requireNonNull(next);
        if (!context.matches(next.contextId(), next.contextSequence())) return Acceptance.STALE;
        // A new attachment restarts revisions, so only the same context sequence orders them.
        boolean sameAttachment = current != null && current.contextId().equals(next.contextId())
            && current.contextSequence() == next.contextSequence();
        if (!sameAttachment || next.boundaryRevision() > current.boundaryRevision()) return Acceptance.CHANGED;
        if (next.boundaryRevision() < current.boundaryRevision()) return Acceptance.STALE;
        return next.equals(current) ? Acceptance.DUPLICATE : Acceptance.CONFLICT;
    }

    public void commitAccepted(BoundaryUpdate next) { current = Objects.requireNonNull(next); }

    public Optional<BoundaryUpdate> current() { return Optional.ofNullable(current); }

    public boolean readyFor(SpatialContextId id, long sequence, long revision) {
        return current != null && current.contextId().equals(id) && current.contextSequence() == sequence
            && current.boundaryRevision() >= revision;
    }

    public void clearForContextChange() { current = null; }
}

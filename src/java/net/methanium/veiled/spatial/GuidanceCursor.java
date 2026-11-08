package net.methanium.veiled.spatial;

import java.util.Optional;
import net.methanium.veiled.spatial.SpatialContextCursor.Acceptance;

/** Empty targets retain their revision so delayed assignments cannot return. */
public final class GuidanceCursor {
    private GuidanceUpdate current;

    public Acceptance accept(SpatialContextCursor context, GuidanceUpdate next) {
        if (!context.matches(next.contextId(), next.contextSequence())) return Acceptance.STALE;
        if (current != null && current.contextId().equals(next.contextId())
                && current.contextSequence() == next.contextSequence()) {
            if (next.targetRevision() < current.targetRevision()) return Acceptance.STALE;
            if (next.targetRevision() == current.targetRevision())
                return next.equals(current) ? Acceptance.DUPLICATE : Acceptance.CONFLICT;
        }
        current = next;
        return Acceptance.CHANGED;
    }

    public Optional<GuidanceTarget> target() { return current == null ? Optional.empty() : current.target(); }
    public void clear() { current = null; }
}

package net.methanium.veiled.spatial;

import java.util.Objects;
import java.util.Optional;

/** Ordering belongs to a connection, not to a match or a world dimension. */
public final class SpatialContextCursor {
    public enum Acceptance { CHANGED, DUPLICATE, STALE, CONFLICT }
    private SpatialContextUpdate current;

    public Acceptance accept(SpatialContextUpdate next) {
        Objects.requireNonNull(next);
        if (current != null) {
            if (next.contextSequence() < current.contextSequence()) return Acceptance.STALE;
            if (next.contextSequence() == current.contextSequence())
                return next.equals(current) ? Acceptance.DUPLICATE : Acceptance.CONFLICT;
        }
        current = next;
        return Acceptance.CHANGED;
    }

    public boolean matches(SpatialContextId id, long sequence) {
        return current != null && current.contextSequence() == sequence
            && current.context().map(view -> view.id().equals(id)).orElse(false);
    }

    public Optional<SpatialContextView> context() {
        return current == null ? Optional.empty() : current.context();
    }

    public void disconnected() { current = null; }
}

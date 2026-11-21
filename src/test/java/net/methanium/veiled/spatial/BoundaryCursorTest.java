package net.methanium.veiled.spatial;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Optional;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.position.boundary.BoundaryReason;
import net.methanium.veiled.position.boundary.BoundarySnapshot;
import net.methanium.veiled.position.boundary.BoundaryVolume;
import net.methanium.veiled.position.boundary.VerticalPolicy;
import net.methanium.veiled.spatial.SpatialContextCursor.Acceptance;
import org.junit.jupiter.api.Test;

final class BoundaryCursorTest {
    private static final BoundarySnapshot SEAT = new BoundarySnapshot(List.of(new BoundaryVolume("seat", BoundaryReason.SEAT,
        new CircularPlayArea(0, 0, 2), new VerticalPolicy.Unbounded())));
    private final SpatialContextCursor context = new SpatialContextCursor();
    private final BoundaryCursor boundaries = new BoundaryCursor();
    private final SpatialContextId id = SpatialContextId.create();

    private void attach(long sequence) {
        context.accept(new SpatialContextUpdate(sequence, Optional.of(new SpatialContextView(id, SpatialContextKind.MATCH, "world", "map", 1, 1))));
    }

    private Acceptance accept(BoundaryUpdate update) {
        var acceptance = boundaries.classify(context, update);
        if (acceptance == Acceptance.CHANGED) boundaries.commitAccepted(update);
        return acceptance;
    }

    @Test void absentIsUnknownWhileAnEmptySnapshotIsAnAuthoritativeTombstone() {
        attach(1);
        assertTrue(boundaries.current().isEmpty());
        assertFalse(boundaries.readyFor(id, 1, 0));
        var seated = new BoundaryUpdate(id, 1, 1, SEAT);
        assertEquals(Acceptance.CHANGED, accept(seated));
        assertEquals(Acceptance.CHANGED, accept(new BoundaryUpdate(id, 1, 2, BoundarySnapshot.EMPTY)));
        assertEquals(Acceptance.STALE, accept(seated));
        assertEquals(BoundarySnapshot.EMPTY, boundaries.current().orElseThrow().snapshot());
        assertTrue(boundaries.readyFor(id, 1, 2));
        assertFalse(boundaries.readyFor(id, 1, 3));
    }

    @Test void equalRevisionsAreDuplicatesOrConflictsAndConflictsKeepTheAcceptedState() {
        attach(1);
        var seated = new BoundaryUpdate(id, 1, 4, SEAT);
        accept(seated);
        assertEquals(Acceptance.DUPLICATE, accept(new BoundaryUpdate(id, 1, 4, SEAT)));
        assertEquals(Acceptance.CONFLICT, accept(new BoundaryUpdate(id, 1, 4, BoundarySnapshot.EMPTY)));
        assertEquals(seated, boundaries.current().orElseThrow());
    }

    @Test void classificationDoesNotCommitUntilGeometryIsInstalled() {
        attach(1);
        assertEquals(Acceptance.CHANGED, boundaries.classify(context, new BoundaryUpdate(id, 1, 1, SEAT)));
        assertTrue(boundaries.current().isEmpty());
    }

    @Test void wrongContextsAndOldAttachmentsAreStaleAndReattachmentRestartsRevisions() {
        attach(1);
        accept(new BoundaryUpdate(id, 1, 7, SEAT));
        assertEquals(Acceptance.STALE, accept(new BoundaryUpdate(SpatialContextId.create(), 1, 8, SEAT)));
        assertEquals(Acceptance.STALE, accept(new BoundaryUpdate(id, 2, 1, SEAT)));
        attach(2);
        boundaries.clearForContextChange();
        assertFalse(boundaries.readyFor(id, 1, 7));
        assertEquals(Acceptance.STALE, accept(new BoundaryUpdate(id, 1, 8, SEAT)));
        assertEquals(Acceptance.CHANGED, accept(new BoundaryUpdate(id, 2, 1, BoundarySnapshot.EMPTY)));
    }

    @Test void disconnectedContextRejectsEveryUpdate() {
        attach(1);
        context.disconnected();
        assertEquals(Acceptance.STALE, accept(new BoundaryUpdate(id, 1, 1, SEAT)));
    }
}

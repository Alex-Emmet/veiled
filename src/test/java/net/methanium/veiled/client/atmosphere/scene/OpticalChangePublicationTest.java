package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.minecraft.core.SectionPos;
import org.junit.jupiter.api.Test;

final class OpticalChangePublicationTest {
    private static final long A = SectionPos.asLong(2, 0, -1), B = SectionPos.asLong(-4, 1, 0);

    @Test
    void surfaceColourChangesReachOnlyTheRadianceStream() {
        var changes = new OpticalChangePublication();
        var published = publishWithColourChange(changes);
        assertEquals(0, published.visibilityRevision());
        assertEquals(0, published.visibility().size());
        assertNull(published.visibility().bounds());
        assertEquals(1, published.radiance().size());
        assertEquals(2, published.radiance().section(0).x);
    }

    @Test
    void visibilityChangesAdvanceTheRevisionAndReachBothStreams() {
        var changes = new OpticalChangePublication();
        changes.visibilityChanged(B);
        var published = publishWithColourChange(changes);
        assertEquals(1, published.visibilityRevision());
        assertEquals(1, published.visibility().size());
        assertEquals(-4, published.visibility().section(0).x);
        assertEquals(2, published.radiance().size());

        changes.publish();
        assertEquals(1, changes.published().visibilityRevision());
        assertEquals(0, changes.published().visibility().size());
        assertEquals(0, changes.published().radiance().size());
    }

    @Test
    void invalidationLeavesBothStreamsUnknownRatherThanEmpty() {
        var changes = new OpticalChangePublication();
        changes.invalidate();
        var published = publishWithColourChange(changes);
        assertEquals(1, published.visibilityRevision());
        assertEquals(-1, published.visibility().size());
        assertNull(published.visibility().bounds());
        assertEquals(-1, published.radiance().size());
        assertNull(published.radiance().bounds());
    }

    @Test
    void unavailableFramesAccumulateUntilOneSnapshotPublishes() {
        var changes = new OpticalChangePublication();
        changes.visibilityChanged(A);
        changes.withdraw();
        assertNull(changes.published());

        changes.visibilityChanged(B);
        changes.publish();
        assertEquals(1, changes.published().visibilityRevision());
        assertEquals(2, changes.published().visibility().size());
    }

    private static OpticalChangePublication.Snapshot publishWithColourChange(OpticalChangePublication changes) {
        changes.radianceChanged(A);
        changes.publish();
        return changes.published();
    }
}

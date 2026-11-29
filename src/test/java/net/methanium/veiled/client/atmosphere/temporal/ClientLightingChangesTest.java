package net.methanium.veiled.client.atmosphere.temporal;

import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ChangeKind;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientLightingChangesTest {
    private final Object world = new Object();
    private final Object connection = new Object();

    @Test
    void freezesOneImmutableBatchAndLeavesLaterChangesForTheNextFrame() {
        var inbox = new ClientLightingChanges(2);
        inbox.freeze(world, connection, false);

        inbox.record(world, 11, 12, 0, ChangeKind.EMISSION);
        var first = inbox.freeze(world, connection, false);
        inbox.record(world, 12, 0, 12, ChangeKind.EMISSION);
        var second = inbox.freeze(world, connection, false);

        assertTrue(first.globalReset());
        assertEquals(11, first.changes().getFirst().position());
        assertEquals(12, first.changes().getFirst().previousEmission());
        assertThrows(UnsupportedOperationException.class, () -> first.changes().clear());
        assertEquals(12, second.changes().getFirst().position());
        assertEquals(first.changes().getFirst().worldEpoch(), second.changes().getFirst().worldEpoch());
        assertFalse(inbox.freeze(world, connection, false).globalReset());
    }

    @Test
    void resetsOnOverflowAndDiscardsChangesFromAnOldWorldOrConnection() {
        var inbox = new ClientLightingChanges(1);
        var oldWorld = new Object();
        var newWorld = new Object();
        inbox.freeze(oldWorld, connection, false);

        inbox.record(oldWorld, 5, 5, 0, ChangeKind.EMISSION);
        inbox.record(oldWorld, 6, 0, 5, ChangeKind.EMISSION);
        assertTrue(inbox.freeze(oldWorld, connection, false).globalReset());
        assertFalse(inbox.freeze(oldWorld, connection, false).globalReset());

        inbox.record(oldWorld, 7, 0, 5, ChangeKind.EMISSION);
        assertTrue(inbox.freeze(newWorld, connection, false).changes().isEmpty());
        inbox.record(oldWorld, 8, 0, 5, ChangeKind.EMISSION);
        assertFalse(inbox.freeze(newWorld, connection, false).globalReset());

        inbox.record(newWorld, 9, 0, 5, ChangeKind.EMISSION);
        var replaced = inbox.freeze(newWorld, new Object(), false);
        assertTrue(replaced.globalReset());
        assertTrue(replaced.changes().isEmpty());
    }

    @Test
    void keepsResettingHistoryWhileTransportIsPendingAndOnTheFirstSettledFrame() {
        var inbox = new ClientLightingChanges(1);
        inbox.freeze(world, connection, false);

        assertTrue(inbox.freeze(world, connection, true).globalReset());
        assertTrue(inbox.freeze(world, connection, true).globalReset());
        assertTrue(inbox.freeze(world, connection, false).globalReset());
        assertFalse(inbox.freeze(world, connection, false).globalReset());
    }
}

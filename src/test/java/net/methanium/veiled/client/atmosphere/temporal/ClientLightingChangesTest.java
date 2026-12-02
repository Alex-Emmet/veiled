package net.methanium.veiled.client.atmosphere.temporal;

import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ChangeKind;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingWork.Snapshot;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientLightingChangesTest {
    private final Object world = new Object();
    private final Object connection = new Object();

    @Test
    void freezesOneImmutableBatchAndLeavesLaterChangesForTheNextFrame() {
        var inbox = new ClientLightingChanges(2);
        inbox.freeze(world, connection, Snapshot.EMPTY, true);

        long source = BlockPos.asLong(-3, 20, 9);
        inbox.record(world, source, 12, 0, ChangeKind.EMISSION);
        var first = inbox.freeze(world, connection, Snapshot.EMPTY, true);
        inbox.record(world, 12, 0, 12, ChangeKind.EMISSION);
        var second = inbox.freeze(world, connection, Snapshot.EMPTY, false);

        assertFalse(first.globalReset());
        assertEquals(new ClientLightingChanges.ReactiveRegion(-17, 6, -5, 12, 35, 24), first.region());
        assertEquals(source, first.changes().getFirst().position());
        assertEquals(12, first.changes().getFirst().previousEmission());
        assertThrows(UnsupportedOperationException.class, () -> first.changes().clear());
        assertTrue(second.globalReset());
        assertEquals(12, second.changes().getFirst().position());
        assertEquals(first.changes().getFirst().worldEpoch(), second.changes().getFirst().worldEpoch());
        assertFalse(inbox.freeze(world, connection, Snapshot.EMPTY, false).globalReset());
    }

    @Test
    void resetsOnOverflowAndDiscardsChangesFromAnOldWorldOrConnection() {
        var inbox = new ClientLightingChanges(1);
        var oldWorld = new Object();
        var newWorld = new Object();
        inbox.freeze(oldWorld, connection, Snapshot.EMPTY, true);

        inbox.record(oldWorld, 5, 5, 0, ChangeKind.EMISSION);
        inbox.record(oldWorld, 6, 0, 5, ChangeKind.EMISSION);
        assertTrue(inbox.freeze(oldWorld, connection, Snapshot.EMPTY, true).globalReset());
        assertFalse(inbox.freeze(oldWorld, connection, Snapshot.EMPTY, false).globalReset());

        inbox.record(oldWorld, 7, 0, 5, ChangeKind.EMISSION);
        assertTrue(inbox.freeze(newWorld, connection, Snapshot.EMPTY, false).changes().isEmpty());
        inbox.record(oldWorld, 8, 0, 5, ChangeKind.EMISSION);
        assertFalse(inbox.freeze(newWorld, connection, Snapshot.EMPTY, false).globalReset());

        inbox.record(newWorld, 9, 0, 5, ChangeKind.EMISSION);
        var replaced = inbox.freeze(newWorld, new Object(), Snapshot.EMPTY, true);
        assertTrue(replaced.globalReset());
        assertTrue(replaced.changes().isEmpty());
    }

    @Test
    void keepsResettingHistoryWhileTransportIsPendingAndOnTheFirstSettledFrame() {
        var pending = new Snapshot(true, null);
        var inbox = new ClientLightingChanges(1);
        inbox.freeze(world, connection, Snapshot.EMPTY, true);

        assertTrue(inbox.freeze(world, connection, pending, true).globalReset());
        assertTrue(inbox.freeze(world, connection, pending, true).globalReset());
        assertTrue(inbox.freeze(world, connection, Snapshot.EMPTY, true).globalReset());
        assertFalse(inbox.freeze(world, connection, Snapshot.EMPTY, true).globalReset());
    }
}

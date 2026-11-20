package net.methanium.veiled.server.connection.network;

import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestProtocol.Status;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameplayReceiptLedgerTest {
    @Test
    void abandonmentAndFaultsSettleTheSequenceWithoutAllowingAnotherInvocation() {
        var receipts = new GameplayReceiptLedger();
        assertEquals(Status.OUT_OF_ORDER, receipts.previous(2, "second").status());
        assertEquals(Status.BUSY, receipts.busy(1, "first").status());
        assertNull(receipts.previous(1, "first"));
        assertEquals(Status.REJECTED, receipts.previous(1, "replacement").status());
        var abandoned = receipts.complete(1, "first", Status.ABANDONED);
        assertEquals(2, abandoned.expectedSequence());
        assertEquals(abandoned, receipts.previous(1, "first"));
        assertNull(receipts.previous(2, "second"));
        receipts.beginInvocation("second");
        var faulted = receipts.previous(2, "second");
        assertEquals(Status.FAULTED, faulted.status());
        assertEquals(faulted, receipts.previous(2, "second"));
        for (long next = 3; next < 100; next++) receipts.complete(next, "body", Status.ACCEPTED);
        assertEquals(Status.RETIRED, receipts.previous(2, "second").status());
    }

    @Test
    void connectionCreditsRefillOnTransportTicksIndependently() {
        var first = new ParticipantIngressBudget(2, 1, 7);
        var other = new ParticipantIngressBudget(2, 1, 7);
        assertTrue(first.spend(7));
        assertTrue(first.spend(7));
        assertFalse(first.spend(7));
        assertTrue(other.spend(7));
        assertTrue(first.spend(8));
        assertFalse(first.spend(8));
        assertTrue(first.spend(20));
        assertTrue(first.spend(20));
        assertFalse(first.spend(20));
    }
}

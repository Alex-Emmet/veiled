package net.methanium.veiled.client.recap;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecapPresentationLeaseTest {
    private RecapPresentationLease lease() { return new RecapPresentationLease(new RecapVisitGate(Duration.ofSeconds(2), Duration.ofSeconds(3), true)); }
    @Test void dataAndReturnAreIndependentAndAcknowledgementIsExplicit() {
        var lease = lease(); lease.contentReady();
        assertFalse(lease.shouldOpen(true)); lease.returned(); assertFalse(lease.shouldOpen(false));
        assertTrue(lease.shouldOpen(true)); lease.opened(true);
        assertFalse(lease.acknowledge(RecapVisitGate.Page.SUMMARY));
        lease.observe(1, RecapVisitGate.Page.SUMMARY, true); lease.observe(2_000_000_001L, RecapVisitGate.Page.SUMMARY, true);
        assertTrue(lease.acknowledge(RecapVisitGate.Page.SUMMARY)); lease.contentReady(); lease.returned();
        assertFalse(lease.shouldOpen(true));
    }
    @Test void childrenPauseRatherThanReleaseTheGate() {
        var lease = lease(); lease.returned(); lease.contentReady(); lease.opened(true);
        lease.observe(1, RecapVisitGate.Page.SUMMARY, true); lease.observe(1_000_000_001L, RecapVisitGate.Page.SUMMARY, true);
        lease.suspended(); lease.observe(2_000_000_001L, RecapVisitGate.Page.SUMMARY, false);
        lease.opened(true); lease.observe(20_000_000_001L, RecapVisitGate.Page.SUMMARY, true);
        assertTrue(lease.locked(RecapVisitGate.Page.SUMMARY));
        lease.observe(21_000_000_001L, RecapVisitGate.Page.SUMMARY, true);
        assertFalse(lease.locked(RecapVisitGate.Page.SUMMARY)); assertTrue(lease.locked(RecapVisitGate.Page.HISTORY));
    }
    @Test void preparationFailureIsEscapableAndCancellationNeverReopens() {
        var lease = lease(); lease.returned(); assertFalse(lease.shouldOpen(true)); lease.terminalFailure();
        lease.opened(true); assertTrue(lease.acknowledge(RecapVisitGate.Page.SUMMARY));
        var cancelled = lease(); cancelled.returned(); cancelled.contentReady(); cancelled.cancel(); assertFalse(cancelled.shouldOpen(true));
    }
    @Test void successfulRetryRestoresTheUnacknowledgedContentGate() {
        var lease = lease(); lease.returned(); lease.terminalFailure(); lease.opened(true);
        assertFalse(lease.locked(RecapVisitGate.Page.SUMMARY));
        lease.contentReady();
        assertTrue(lease.locked(RecapVisitGate.Page.SUMMARY));
        assertFalse(lease.acknowledge(RecapVisitGate.Page.SUMMARY));
        lease.observe(1, RecapVisitGate.Page.SUMMARY, true);
        lease.observe(2_000_000_001L, RecapVisitGate.Page.SUMMARY, true);
        assertTrue(lease.acknowledge(RecapVisitGate.Page.SUMMARY));
    }
    @Test void aNewRevisionWaitsForContentAfterAnEarlierFailure() {
        var lease = lease(); lease.returned(); lease.terminalFailure();
        assertTrue(lease.shouldOpen(true));
        lease.contentPending();
        assertFalse(lease.shouldOpen(true));
        lease.contentReady(); lease.opened(true);
        assertTrue(lease.locked(RecapVisitGate.Page.SUMMARY));
    }
}

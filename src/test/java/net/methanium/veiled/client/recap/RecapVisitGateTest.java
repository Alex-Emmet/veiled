package net.methanium.veiled.client.recap;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import static net.methanium.veiled.client.recap.RecapVisitGate.Page.*;
import static org.junit.jupiter.api.Assertions.*;

class RecapVisitGateTest {
    @Test void countsOnlyConsecutiveVisibleSamplesAndDoesNotRestart() {
        var gate = new RecapVisitGate(Duration.ofNanos(10), Duration.ofNanos(5), true);
        gate.observe(0, SUMMARY, true);
        gate.observe(4, SUMMARY, true);
        gate.observe(100, SUMMARY, false);
        gate.observe(200, SUMMARY, true);
        assertEquals(6, gate.remainingNanos(SUMMARY));
        gate.observe(206, SUMMARY, true);
        assertFalse(gate.locked(SUMMARY));
        gate.observe(207, HISTORY, true);
        gate.observe(210, HISTORY, true);
        gate.observe(211, SUMMARY, true);
        gate.observe(212, HISTORY, true);
        assertEquals(2, gate.remainingNanos(HISTORY));
        gate.observe(214, HISTORY, true);
        assertFalse(gate.locked(HISTORY));
    }

    @Test void manualAndSystemTransitionsReleaseBothPages() {
        var gate = new RecapVisitGate(Duration.ofSeconds(1), Duration.ofSeconds(1), true);
        gate.reopenFromEnvelope();
        assertFalse(gate.locked(SUMMARY));
        assertFalse(gate.locked(HISTORY));
        var other = new RecapVisitGate(Duration.ZERO, Duration.ofSeconds(1), true);
        assertFalse(other.locked(SUMMARY));
        other.releaseForSystemTransition();
        assertFalse(other.locked(HISTORY));
        assertThrows(IllegalArgumentException.class,
            () -> new RecapVisitGate(Duration.ofNanos(-1), Duration.ZERO, true));
    }
}

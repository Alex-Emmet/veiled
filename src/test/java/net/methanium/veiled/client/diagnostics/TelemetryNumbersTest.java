package net.methanium.veiled.client.diagnostics;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.telemetry.TelemetryIncident;
import net.methanium.veiled.telemetry.TelemetryNumbers;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TelemetryNumbersTest {
    @Test void preservesLongPrecisionAndRejectsAmbiguousAttributes() {
        long nanos = 9_007_199_254_740_993L;
        var numbers = new TelemetryNumbers(Map.of("execution_ns", nanos), Map.of("ratio", 0.5));
        assertEquals(nanos, numbers.attributes().get("execution_ns"));
        assertThrows(IllegalArgumentException.class, () -> new TelemetryNumbers(Map.of(), Map.of("ratio", Double.NaN)));
        assertThrows(IllegalArgumentException.class, () -> new TelemetryNumbers(Map.of("same", 1L), Map.of("same", 1.0)));
        assertThrows(IllegalArgumentException.class, () -> new TelemetryIncident(UUID.randomUUID(), 1, "test", TelemetryIncident.Level.INFO,
            Map.of("execution_ns", "1"), numbers, List.of(), List.of(), null));
    }

    @Test void asyncFailuresKeepCancellationAndTimeoutDistinct() {
        assertEquals(WorkOutcome.CANCELLED, WorkOutcome.of(new java.util.concurrent.CompletionException(new java.util.concurrent.CancellationException())));
        assertEquals(WorkOutcome.TIMED_OUT, WorkOutcome.of(new java.util.concurrent.ExecutionException(new java.util.concurrent.TimeoutException())));
        assertEquals(WorkOutcome.FAILED, WorkOutcome.of(new IllegalStateException()));
        assertEquals(WorkOutcome.COMPLETED, WorkOutcome.of(null));
    }
}

package net.methanium.veiled.telemetry;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class TelemetryPersistenceTest {
    @TempDir Path directory;

    private static TelemetryIncident fatal() {
        return new TelemetryIncident(UUID.randomUUID(), System.currentTimeMillis(), "client.error", TelemetryIncident.Level.ERROR,
            Map.of("failure_point", "CLIENT_CRASH"), TelemetryNumbers.EMPTY, List.of("client.crash"), List.of(), null);
    }

    @Test void receiptRequiresTheActualTransportPersistenceAndOutboxOwnership() throws Exception {
        var policy = new TelemetryPolicy("", "veiled@test+development", "development", false, TelemetryLimits.defaults());
        try (var owner = new TelemetryRuntime(policy, directory)) {
            var admitted = owner.submitPersisted(fatal());
            assertTrue(admitted.admitted());
            boolean durable = admitted.persisted().get(10, TimeUnit.SECONDS);
            assertEquals(owner.status().storageState().equals("DURABLE"), durable);
            assertEquals(0, owner.status().accepted(), "Local persistence was confused with remote acceptance");
            try (var contender = new TelemetryRuntime(policy, directory)) {
                var locked = contender.submitPersisted(fatal());
                assertTrue(locked.admitted());
                assertFalse(locked.persisted().get(10, TimeUnit.SECONDS), "An unowned outbox claimed a persistence receipt");
                assertEquals("LOCK_UNAVAILABLE", contender.status().storageState());
            }
        }
    }

    @Test void inMemoryCaptureAndClosedAdmissionNeverClaimDurability() throws Exception {
        var policy = new TelemetryPolicy("", "veiled@test+development", "development", false, TelemetryLimits.defaults());
        var runtime = new TelemetryRuntime(policy, directory, new InMemoryTelemetryTransport(32, 1024 * 1024));
        try {
            var admitted = runtime.submitPersisted(fatal());
            assertTrue(admitted.admitted());
            assertFalse(admitted.persisted().get(10, TimeUnit.SECONDS));
        } finally { runtime.close(); }
        var rejected = runtime.submitPersisted(fatal());
        assertFalse(rejected.admitted());
        assertFalse(rejected.persisted().join());
    }
}

package net.methanium.veiled.client.diagnostics;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.telemetry.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TelemetrySerializationTest {
    @Test void pinnedSdkPreservesNumbersAndGroupingInLogsEventsAndOperations() {
        var memory = new InMemoryTelemetryTransport(64, 4 * 1024 * 1024);
        var runtime = new TelemetryRuntime(new TelemetryPolicy("", "veiled@test", "development", false, TelemetryLimits.defaults()), Path.of("unused"), memory);
        var numbers = new TelemetryNumbers(Map.of("measured_count", 9_007_199_254_740_993L), Map.of("ratio", 0.5));
        assertTrue(runtime.submit(TelemetryIncident.info("fixture.log", Map.of("stage", "VERIFY"), numbers)));
        assertTrue(runtime.submit(new TelemetryIncident(UUID.randomUUID(), 1000, "fixture.error", TelemetryIncident.Level.ERROR,
            Map.of(), numbers, List.of("fixture.error", "{{ default }}"), List.of(), null)));
        assertTrue(runtime.submit(TelemetryIncident.info("client.operation", Map.of("stage", "HOST_PREPARATION", "outcome", "failed"),
            new TelemetryNumbers(Map.of("started_unix_ms", 1000L, "duration_nanos", 2000000L, "units", 3L), Map.of()))));
        runtime.close(10000);
        String wire = memory.envelopes().stream().map(bytes -> new String(bytes, StandardCharsets.UTF_8))
            .collect(java.util.stream.Collectors.joining("\n"));
        assertTrue(wire.contains("fixture.log"), wire);
        assertTrue(wire.contains("\"value\":9007199254740993"), wire);
        assertTrue(wire.contains("\"measured_count\":9007199254740993"), wire);
        assertTrue(wire.contains("\"fingerprint\":[\"fixture.error\",\"{{ default }}\"]"), wire);
        assertTrue(wire.contains("\"duration_nanos\":2000000"), wire);
        assertTrue(wire.contains("internal_error"), wire);
    }
}

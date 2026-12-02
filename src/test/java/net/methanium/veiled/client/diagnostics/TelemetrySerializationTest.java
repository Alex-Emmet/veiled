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
    @Test void pinnedSdkPreservesNumbersAndGroupingInLogsEventsAndOperations() throws Exception {
        var memory = new InMemoryTelemetryTransport(64, 4 * 1024 * 1024);
        var runtime = new TelemetryRuntime(new TelemetryPolicy("", "veiled@test", "development", false, TelemetryLimits.defaults()), Path.of("unused"), memory);
        long large = 9_007_199_254_740_993L;
        assertTrue(runtime.submit(TelemetryObservation.info("performance.gauge", Map.of("gauge", "SERVER_NEXT_TICK_PENDING"),
            new TelemetryNumbers(Map.of("value", large), Map.of()))));
        var trace = TraceLink.root();
        var operationId = UUID.randomUUID();
        var child = trace.child();
        assertTrue(runtime.submit(new TelemetryIncident(UUID.randomUUID(), 1000, "client.error", TelemetryIncident.Level.ERROR,
            IncidentKind.ERROR, CaptureOrigin.HANDLED_FAILURE, Map.of("failure_point", "HOST_PREPARATION"),
            new TelemetryNumbers(Map.of("frame_interval_nanos", large), Map.of()),
            List.of("client.error", "{{ default }}"), List.of(), trace, null)));
        assertTrue(runtime.submit(new TelemetryOperation(operationId, 1000, "client.operation",
            Map.of("stage", "HOST_PREPARATION", "operation_id", operationId.toString()),
            new TelemetryNumbers(Map.of("units", 3L), Map.of()), trace, 2_000_000, OperationOutcome.FAILED,
            List.of(new OperationSpan(child, "MAP_CATALOGUE_LOOKUP", 1000, 2000, OperationOutcome.COMPLETED, TelemetryNumbers.EMPTY)))));
        runtime.close(10000);
        String wire = memory.envelopes().stream().map(bytes -> new String(bytes, StandardCharsets.UTF_8))
            .collect(java.util.stream.Collectors.joining("\n"));
        assertTrue(wire.contains("performance.gauge"), wire);
        assertTrue(wire.contains("\"value\":9007199254740993"), wire);
        assertTrue(wire.contains("\"frame_interval_nanos\":9007199254740993"), wire);
        assertTrue(wire.contains("\"fingerprint\":[\"client.error\",\"{{ default }}\"]"), wire);
        assertTrue(wire.contains("internal_error"), wire);
        var sdk = new io.sentry.SentryOptions().getSerializer();
        io.sentry.protocol.SentryTransaction transaction = null;
        io.sentry.SentryEvent event = null;
        for (byte[] bytes : memory.envelopes()) {
            var envelope = sdk.deserializeEnvelope(new java.io.ByteArrayInputStream(bytes));
            for (var item : envelope.getItems()) {
                if (item.getHeader().getType() == io.sentry.SentryItemType.Transaction) transaction = item.getTransaction(sdk);
                if (item.getHeader().getType() == io.sentry.SentryItemType.Event) event = item.getEvent(sdk);
            }
        }
        assertNotNull(transaction);
        assertNotNull(event);
        var expectedTrace = new io.sentry.protocol.SentryId(trace.traceId());
        assertEquals(expectedTrace, transaction.getContexts().getTrace().getTraceId());
        assertEquals(expectedTrace, event.getContexts().getTrace().getTraceId());
        assertEquals(trace.spanId(), transaction.getContexts().getTrace().getSpanId().toString());
        assertEquals(trace.spanId(), transaction.getSpans().getFirst().getParentSpanId().toString());
        assertEquals(child.spanId(), transaction.getSpans().getFirst().getSpanId().toString());
        assertEquals(1.0, transaction.getStartTimestamp());
    }
}

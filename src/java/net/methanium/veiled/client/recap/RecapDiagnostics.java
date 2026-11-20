package net.methanium.veiled.client.recap;

import java.util.Map;
import net.methanium.veiled.telemetry.*;

// Enum-only context deliberately excludes sentences, names, ballots and player identities.
public final class RecapDiagnostics {
    public enum Event { DEFERRED, PRESENTATION, RETRY, REFERENCE_MISSING, TEMPLATE_INVALID, TOOLTIP_LAYOUT }
    public enum Reason { RETURN, CONTENT, DESTINATION, CONNECTION, ROLE, TERM, TEMPLATE, REBUILT, CACHED }
    private RecapDiagnostics() {}
    public static void record(Event event, Enum<?> reason, long count) {
        try { TelemetryHub.submit(TelemetryObservation.info("client.recap." + event.name().toLowerCase(java.util.Locale.ROOT),
            Map.of("reason", reason.name()), new TelemetryNumbers(Map.of("count", count), Map.of()))); }
        catch (RuntimeException | LinkageError failure) { TelemetryHub.schemaRejected(); }
    }
}

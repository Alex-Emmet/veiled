package net.methanium.veiled.client.diagnostics;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import net.methanium.veiled.debug.client.DiagnosticJson;
import net.methanium.veiled.debug.client.DiagnosticReport;
import net.methanium.veiled.telemetry.TelemetryIncident;

/** Projects root diagnostic types into the neutral process-owned exporter contract. */
public final class SentryDiagnosticTransport {
    private SentryDiagnosticTransport() {}

    public static TelemetryIncident project(DiagnosticReport report, byte[] json) {
        if (json == null || json.length == 0 || json.length > DiagnosticJson.MAX_BYTES)
            throw new IllegalArgumentException("Diagnostic attachment has an invalid size");
        var context = new HashMap<>(report.context());
        context.put("component", "client");
        context.put("schema", Integer.toString(DiagnosticReport.SCHEMA_VERSION));
        context.put("diagnostic_session", report.diagnosticSession().toString());
        context.put("fingerprint", report.fingerprint());
        if (report.signal() != null) context.put("signal", report.signal().name());
        if (report.failurePoint() != null) context.put("failure_point", report.failurePoint().name());
        var failures = new ArrayList<TelemetryIncident.Failure>();
        if (report.failure() != null) {
            // Sentry represents root cause first, each stack in oldest-frame-first order.
            var causes = report.failure().causes();
            for (int i = causes.size() - 1; i >= 0; i--) {
                var cause = causes.get(i);
                var frames = new ArrayList<TelemetryIncident.Frame>();
                for (int j = cause.frames().size() - 1; j >= 0; j--) {
                    var frame = cause.frames().get(j);
                    frames.add(new TelemetryIncident.Frame(frame.declaringClass(), frame.method(), frame.sourceFile(), frame.line()));
                }
                failures.add(new TelemetryIncident.Failure(cause.type(), frames));
            }
            context.put("stack_truncated", Boolean.toString(report.failure().truncated()));
        }
        return new TelemetryIncident(report.id(), report.unixMillis(),
            "client." + report.kind().name().toLowerCase(Locale.ROOT), switch (report.kind()) {
                case ERROR -> TelemetryIncident.Level.ERROR;
                case FRAME_STALL, ANOMALY -> TelemetryIncident.Level.WARNING;
                case MANUAL, TEST_UPLOAD -> TelemetryIncident.Level.INFO;
            }, context, new net.methanium.veiled.telemetry.TelemetryNumbers(java.util.Map.of(
                "frame_interval_nanos", report.frameIntervalNanos(), "baseline_nanos", report.baselineNanos()), java.util.Map.of()),
            report.kind() == DiagnosticReport.Kind.ERROR
                ? List.of("client.error", report.failurePoint().name(), "{{ default }}") : List.of(report.fingerprint()),
            List.copyOf(failures), json);
    }
}

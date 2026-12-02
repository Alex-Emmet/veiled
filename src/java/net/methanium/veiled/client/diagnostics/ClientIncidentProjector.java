package net.methanium.veiled.client.diagnostics;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import net.methanium.veiled.debug.client.DiagnosticJson;
import net.methanium.veiled.debug.client.DiagnosticReport;
import net.methanium.veiled.telemetry.TelemetryIncident;
import net.methanium.veiled.telemetry.CaptureOrigin;
import net.methanium.veiled.telemetry.IncidentKind;
import net.methanium.veiled.telemetry.TraceLink;

/** Projects root diagnostic types into the neutral process-owned exporter contract. */
public final class ClientIncidentProjector {
    private ClientIncidentProjector() {}

    public static TelemetryIncident project(DiagnosticReport report, byte[] json) { return project(report, json, null); }

    public static TelemetryIncident project(DiagnosticReport report, byte[] json, TraceLink trace) {
        if (json == null || json.length == 0 || json.length > DiagnosticJson.MAX_BYTES)
            throw new IllegalArgumentException("Diagnostic attachment has an invalid size");
        return incident(report, json, trace);
    }

    static TelemetryIncident terminal(DiagnosticReport report) {
        if (report.failurePoint() != net.methanium.veiled.debug.client.DiagnosticFailurePoint.CLIENT_CRASH)
            throw new IllegalArgumentException("Terminal projection requires the client crash boundary");
        return incident(report, null, null);
    }

    private static TelemetryIncident incident(DiagnosticReport report, byte[] json, TraceLink trace) {
        var context = new HashMap<>(report.context());
        context.put("component", "client");
        context.put("schema", Integer.toString(DiagnosticReport.SCHEMA_VERSION));
        context.put("diagnostic_session", report.diagnosticSession().toString());
        context.put("fingerprint", report.fingerprint());
        if (report.signal() != null) context.put("signal", report.signal().name());
        if (report.failurePoint() != null) context.put("failure_point", report.failurePoint().name());
        var measurements = new HashMap<String, Long>();
        measurements.put("frame_interval_nanos", report.frameIntervalNanos());
        measurements.put("baseline_nanos", report.baselineNanos());
        if (report.detectorKind() != null) context.put("detector_kind", report.detectorKind().name());
        if (report.targetBudgetNanos() > 0) {
            measurements.put("target_budget_nanos", report.targetBudgetNanos());
            context.put("sustained_evidence", "OVER_BUDGET");
        }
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
        var kind = switch (report.kind()) {
            case ERROR -> IncidentKind.ERROR;
            case FRAME_STALL -> IncidentKind.FRAME_STALL;
            case ANOMALY -> IncidentKind.ANOMALY;
            case MANUAL -> IncidentKind.USER_REPORT;
            case TEST_UPLOAD -> IncidentKind.CONNECTION_TEST;
        };
        var origin = switch (report.kind()) {
            case ERROR -> report.failurePoint().name().equals("CLIENT_CRASH")
                ? CaptureOrigin.TERMINAL_CLIENT_CRASH : CaptureOrigin.HANDLED_FAILURE;
            case FRAME_STALL, ANOMALY -> CaptureOrigin.DIAGNOSTIC_SIGNAL;
            case MANUAL, TEST_UPLOAD -> CaptureOrigin.USER_ACTION;
        };
        return new TelemetryIncident(report.id(), report.unixMillis(),
            "client." + report.kind().name().toLowerCase(Locale.ROOT), switch (report.kind()) {
                case ERROR -> TelemetryIncident.Level.ERROR;
                case FRAME_STALL, ANOMALY -> TelemetryIncident.Level.WARNING;
                case MANUAL, TEST_UPLOAD -> TelemetryIncident.Level.INFO;
            }, kind, origin, context, new net.methanium.veiled.telemetry.TelemetryNumbers(measurements, java.util.Map.of()),
            report.kind() == DiagnosticReport.Kind.ERROR
                ? List.of("client.error", report.failurePoint().name(), "{{ default }}") : List.of(report.fingerprint()),
            List.copyOf(failures), trace, json);
    }
}

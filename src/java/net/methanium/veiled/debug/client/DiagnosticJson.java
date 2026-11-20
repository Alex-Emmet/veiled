package net.methanium.veiled.debug.client;

/** Explicit serialization prevents future domain fields from entering diagnostics accidentally. */
public final class DiagnosticJson {
    public static final int MAX_BYTES = 1_048_576;
    private DiagnosticJson() {}

    public static String encode(DiagnosticReport report) {
        StringBuilder out = new StringBuilder(16_384);
        out.append("{\"schema_version\":").append(DiagnosticReport.SCHEMA_VERSION);
        field(out, "report_id", report.id().toString());
        field(out, "diagnostic_session", report.diagnosticSession().toString());
        number(out, "unix_millis", report.unixMillis());
        field(out, "kind", report.kind().name());
        if (report.signal() != null) field(out, "signal", report.signal().name());
        field(out, "fingerprint", report.fingerprint());
        number(out, "frame_interval_nanos", report.frameIntervalNanos());
        number(out, "baseline_nanos", report.baselineNanos());
        if (report.detectorKind() != null) field(out, "detector_kind", report.detectorKind().name());
        if (report.targetBudgetNanos() > 0) number(out, "target_budget_nanos", report.targetBudgetNanos());
        out.append(",\"context\":{");
        boolean comma = false;
        for (var entry : new java.util.TreeMap<>(report.context()).entrySet()) {
            if (comma) out.append(',');
            string(out, entry.getKey()); out.append(':'); string(out, entry.getValue()); comma = true;
        }
        out.append("},\"failure\":");
        if (report.failure() == null) out.append("null");
        else {
            out.append("{\"point\":"); string(out, report.failurePoint().name());
            out.append(",\"truncated\":").append(report.failure().truncated()).append(",\"causes\":[");
            comma = false;
            for (var cause : report.failure().causes()) {
                if (comma) out.append(',');
                out.append("{\"type\":"); string(out, cause.type()); out.append(",\"frames\":[");
                boolean frameComma = false;
                for (var frame : cause.frames()) {
                    if (frameComma) out.append(',');
                    out.append("{\"class\":"); string(out, frame.declaringClass());
                    field(out, "method", frame.method()); field(out, "file", frame.sourceFile());
                    number(out, "line", frame.line()); out.append('}'); frameComma = true;
                }
                out.append("]}"); comma = true;
            }
            out.append("]}");
        }
        out.append(",\"application_frames\":[");
        comma = false;
        for (var frame : report.timeline().frames()) {
            if (comma) out.append(',');
            out.append("{\"start_offset_nanos\":").append(frame.startedNanos() - report.triggerNanos());
            number(out, "interval_nanos", frame.durationNanos());
            field(out, "workload", frame.workload().name()); out.append('}'); comma = true;
        }
        out.append("],\"work_spans\":[");
        comma = false;
        for (var span : report.timeline().spans()) {
            if (comma) out.append(',');
            out.append("{\"stage\":"); string(out, span.stage().name());
            number(out, "start_offset_nanos", span.startedNanos() - report.triggerNanos());
            number(out, "wall_duration_nanos", span.durationNanos());
            number(out, "work_units", span.units()); out.append('}'); comma = true;
        }
        out.append("],\"ui_history\":[");
        comma = false;
        for (var mark : report.uiHistory()) {
            if (comma) out.append(',');
            out.append("{\"offset_nanos\":").append(mark.atNanos() - report.triggerNanos());
            field(out, "reason", mark.reason().name());
            field(out, "from", mark.from().name()); field(out, "to", mark.to().name());
            out.append(",\"required\":").append(mark.required());
            out.append(",\"permitted_child\":").append(mark.permittedChild());
            out.append(",\"edit_setup\":").append(mark.editSetup()).append('}');
            comma = true;
        }
        out.append("]}");
        return out.toString();
    }

    private static void field(StringBuilder out, String key, String value) {
        out.append(','); string(out, key); out.append(':'); string(out, value);
    }
    private static void number(StringBuilder out, String key, long value) {
        out.append(','); string(out, key); out.append(':').append(value);
    }
    private static void string(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (ch < 32 || Character.isSurrogate(ch)) {
                        out.append("\\u");
                        String hex = Integer.toHexString(ch);
                        out.append("0000", 0, 4 - hex.length()).append(hex);
                    } else out.append(ch);
                }
            }
        }
        out.append('"');
    }
}

package net.methanium.veiled.telemetry;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Values and attachments must already be projected through the caller's privacy allowlist. */
public record TelemetryIncident(UUID id, long unixMillis, String category, Level level,
        IncidentKind kind, CaptureOrigin origin, Map<String, String> context, TelemetryNumbers numbers,
        List<String> grouping, List<Failure> failures, TraceLink trace, byte[] attachment) implements TelemetryRecord {
    public TelemetryIncident(UUID id, long unixMillis, String category, Level level,
            Map<String, String> context, TelemetryNumbers numbers, List<String> grouping, List<Failure> failures, byte[] attachment) {
        this(id, unixMillis, category, level, legacyKind(category), legacyOrigin(category, context), context, numbers, grouping, failures, null, attachment);
    }

    private static IncidentKind legacyKind(String category) {
        return switch (category) {
            case "client.frame_stall" -> IncidentKind.FRAME_STALL;
            case "client.anomaly" -> IncidentKind.ANOMALY;
            case "client.manual" -> IncidentKind.USER_REPORT;
            case "client.test_upload" -> IncidentKind.CONNECTION_TEST;
            case "client.watchdog.stalled", "server.watchdog.stalled" -> IncidentKind.WATCHDOG;
            default -> IncidentKind.ERROR;
        };
    }

    private static CaptureOrigin legacyOrigin(String category, Map<String, String> context) {
        return switch (legacyKind(category)) {
            case FRAME_STALL, ANOMALY -> CaptureOrigin.DIAGNOSTIC_SIGNAL;
            case WATCHDOG -> CaptureOrigin.WATCHDOG_SAMPLE;
            case USER_REPORT, CONNECTION_TEST -> CaptureOrigin.USER_ACTION;
            case ERROR -> "CLIENT_CRASH".equals(context.get("failure_point")) ? CaptureOrigin.TERMINAL_CLIENT_CRASH : CaptureOrigin.HANDLED_FAILURE;
        };
    }
    public TelemetryIncident(UUID id, long unixMillis, String category, Level level,
            Map<String, String> context, List<Failure> failures, byte[] attachment) {
        this(id, unixMillis, category, level, context, TelemetryNumbers.EMPTY, List.of(), failures, attachment);
    }
    public enum Level { INFO, WARNING, ERROR }
    public record Frame(String className, String method, String fileName, int line) {}
    public record Failure(String type, List<Frame> frames) {
        public Failure {
            frames = List.copyOf(frames);
            if (type == null || type.length() > 256 || frames.size() > 128) throw new IllegalArgumentException("Invalid failure");
            for (var frame : frames) {
                if (frame.className() == null || frame.className().length() > 256 || frame.method() == null || frame.method().length() > 256
                        || (frame.fileName() != null && (frame.fileName().length() > 256 || frame.fileName().contains("/") || frame.fileName().contains("\\"))))
                    throw new IllegalArgumentException("Invalid failure frame");
            }
        }
    }
    public TelemetryIncident {
        java.util.Objects.requireNonNull(level);
        context = Map.copyOf(context);
        failures = List.copyOf(failures);
        TelemetrySchema.validateIncident(id, unixMillis, category, context, numbers);
        TelemetrySchema.incident(kind, origin, context, failures);
        grouping = List.copyOf(grouping);
        if (grouping.size() > 8 || grouping.stream().anyMatch(value -> !value.equals("{{ default }}")
                && !value.matches("[A-Za-z0-9_.:-]{1,160}"))) throw new IllegalArgumentException("Invalid grouping");
        attachment = attachment == null ? null : attachment.clone();
        if (failures.size() > 16 || attachment != null && attachment.length > 1024 * 1024)
            throw new IllegalArgumentException("Incident exceeds limits");
    }

    @Override public DeliveryPriority priority() {
        return switch (origin) {
            case TERMINAL_INITIALIZATION_FAILURE, TERMINAL_CLIENT_CRASH, TERMINAL_SERVICE_FAILURE -> DeliveryPriority.TERMINAL;
            case HANDLED_FAILURE, WATCHDOG_SAMPLE, DIAGNOSTIC_SIGNAL -> DeliveryPriority.ERROR;
            case USER_ACTION -> DeliveryPriority.ROUTINE;
        };
    }

    @Override public byte[] attachment() { return attachment == null ? null : attachment.clone(); }
}

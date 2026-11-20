package net.methanium.veiled.debug.client;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Only this allowlisted DTO crosses the local export / remote transport boundary. */
public record DiagnosticReport(UUID id, UUID diagnosticSession, long unixMillis, long triggerNanos,
        Kind kind, DiagnosticFailurePoint failurePoint, SanitizedFailure failure,
        long frameIntervalNanos, long baselineNanos, Map<String, String> context,
        ClientFlightRecorder.Snapshot timeline, DiagnosticSignal signal, java.util.List<UiMark> uiHistory,
        DetectorKind detectorKind, long targetBudgetNanos) {
    public enum Kind { ERROR, FRAME_STALL, MANUAL, TEST_UPLOAD, ANOMALY }
    public enum DetectorKind { RELATIVE_FRAME, SUSTAINED_BUDGET }
    public static final int SCHEMA_VERSION = 3;
    public static final Set<String> CONTEXT_KEYS = Set.of(
        "release", "build", "minecraft", "loader", "java", "java_vendor", "os", "arch",
        "operation_id", "parent_operation_id", "connection_generation", "configuration_revision",
        "gpu_vendor", "gpu_name", "gpu_driver", "graphics_backend",
        "window_width", "window_height", "vsync", "render_distance", "frame_limit", "fullscreen", "frame_budget_source", "work_origin",
        "transparency", "phase", "screen", "sprinting", "moving", "focused",
        "heap_used_bytes", "heap_max_bytes", "gc_collections", "gc_collection_millis",
        "diagnostics_dropped", "frames_observed", "eligible_frames_observed", "workload", "navigation_reason",
        "room_surface", "startup_stage", "panorama_state", "map_operation_stage", "voice_state", "launch_mode", "selection_matches", "voice_activation_mode");
    private static final Map<String,Set<String>> PRESENTATION_VALUES=Map.of(
        "room_surface",Set.of("PRIVATE_ROOM","PREPARING_MATCH","ACTIVE_PARTICIPANT","ACTIVE_OBSERVER","PUBLIC_LOBBY"),
        "startup_stage",Set.of("WAITING","PREPARING","MATCH_ACTIVE","RETURNING","RECOVERING","CLOSING"),
        "panorama_state",Set.of("FALLBACK","READY","REPLACING"),
        "map_operation_stage",Set.of("IDLE","QUEUED","AUTHENTICATING","DOWNLOADING","VERIFYING_ARCHIVE","EXTRACTING","VALIDATING_CONTENT","PROMOTING_CACHE","READY_TO_COMMIT","COMMITTING","COMPLETED","CANCELLED","FAILED"),
        "voice_state",Set.of("DISCONNECTED","DISABLED","MUTED","CONNECTED","TALKING"),
        "launch_mode",Set.of("HOST_SELECTED","RESUME_PROFILE"),
        "selection_matches",Set.of("true","false"),
        "voice_activation_mode",Set.of("VOICE","PUSH_TO_TALK","UNAVAILABLE"));

    public DiagnosticReport(UUID id, UUID diagnosticSession, long unixMillis, long triggerNanos,
            Kind kind, DiagnosticFailurePoint failurePoint, SanitizedFailure failure,
            long frameIntervalNanos, long baselineNanos, Map<String, String> context,
            ClientFlightRecorder.Snapshot timeline) {
        this(id, diagnosticSession, unixMillis, triggerNanos, kind, failurePoint, failure,
            frameIntervalNanos, baselineNanos, context, timeline, null, java.util.List.of());
    }

    public DiagnosticReport(UUID id, UUID diagnosticSession, long unixMillis, long triggerNanos,
            Kind kind, DiagnosticFailurePoint failurePoint, SanitizedFailure failure,
            long frameIntervalNanos, long baselineNanos, Map<String, String> context,
            ClientFlightRecorder.Snapshot timeline, DiagnosticSignal signal, java.util.List<UiMark> uiHistory) {
        this(id, diagnosticSession, unixMillis, triggerNanos, kind, failurePoint, failure, frameIntervalNanos, baselineNanos,
            context, timeline, signal, uiHistory, kind == Kind.FRAME_STALL ? DetectorKind.RELATIVE_FRAME : null, 0);
    }

    public DiagnosticReport {
        java.util.Objects.requireNonNull(id);
        java.util.Objects.requireNonNull(diagnosticSession);
        java.util.Objects.requireNonNull(kind);
        java.util.Objects.requireNonNull(timeline);
        if (kind == Kind.ERROR && (failurePoint == null || failure == null))
            throw new IllegalArgumentException("Error report requires a sanitized failure");
        if (kind == Kind.ANOMALY && (signal == null || failure != null || failurePoint != null))
            throw new IllegalArgumentException("Anomaly requires a signal without an exception");
        if ((kind == Kind.FRAME_STALL) != (detectorKind != null) || targetBudgetNanos < 0
                || (detectorKind == DetectorKind.SUSTAINED_BUDGET) != (targetBudgetNanos > 0)
                || detectorKind == DetectorKind.SUSTAINED_BUDGET && baselineNanos != 0)
            throw new IllegalArgumentException("Inconsistent stall detector evidence");
        if (kind == Kind.TEST_UPLOAD && (failure != null || signal != null || !timeline.frames().isEmpty()
                || !timeline.spans().isEmpty() || !uiHistory.isEmpty()))
            throw new IllegalArgumentException("Connection test cannot contain gameplay history");
        uiHistory = java.util.List.copyOf(uiHistory);
        if (uiHistory.size() > UiHistory.CAPACITY) throw new IllegalArgumentException("UI history exceeds policy");
        Map<String, String> safe = new LinkedHashMap<>();
        context.forEach((key, value) -> {
            if (CONTEXT_KEYS.contains(key) && value != null) {
                if ((key.equals("operation_id") || key.equals("parent_operation_id"))
                        && !value.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) return;
                if (key.equals("connection_generation") || key.equals("configuration_revision")) {
                    if (!value.matches("[0-9]{1,19}")) return;
                    try { if (Long.parseLong(value) < 0) return; }
                    catch (NumberFormatException invalid) { return; }
                }
                if (key.equals("workload") && !enumValue(DiagnosticWorkload.class, value)
                        || key.equals("navigation_reason") && !enumValue(NavigationReason.class, value)) return;
                if(PRESENTATION_VALUES.containsKey(key) && !PRESENTATION_VALUES.get(key).contains(value))return;
                if (key.equals("frame_budget_source") && !Set.of("unknown", "configured_cap").contains(value)) return;
                if (key.equals("work_origin") && !Set.of("current", "stale_connection").contains(value)) return;
                String text = value.replaceAll("[\\p{Cntrl}]", " ");
                safe.put(key, text.substring(0, Math.min(180, text.length())));
            }
        });
        context = Map.copyOf(safe);
    }

    public String fingerprint() {
        return switch (kind) {
            case ERROR -> failure.fingerprint(failurePoint);
            case ANOMALY -> "veiled.client.anomaly." + signal.name().toLowerCase(java.util.Locale.ROOT);
            case FRAME_STALL -> "veiled.client.frame_stall." + context.getOrDefault("workload", "OTHER");
            case MANUAL -> "veiled.client.manual";
            case TEST_UPLOAD -> "veiled.client.test_upload";
        };
    }

    private static <E extends Enum<E>> boolean enumValue(Class<E> type, String value) {
        try { Enum.valueOf(type, value); return true; }
        catch (IllegalArgumentException invalid) { return false; }
    }
}

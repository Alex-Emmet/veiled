package net.methanium.veiled.debug.client;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Only this allowlisted DTO crosses the local export / remote transport boundary. */
public record DiagnosticReport(UUID id, UUID diagnosticSession, long unixMillis, long triggerNanos,
        Kind kind, DiagnosticFailurePoint failurePoint, SanitizedFailure failure,
        long frameIntervalNanos, long baselineNanos, Map<String, String> context,
        ClientFlightRecorder.Snapshot timeline) {
    public enum Kind { ERROR, FRAME_STALL, MANUAL, TEST_UPLOAD }
    public static final int SCHEMA_VERSION = 1;
    public static final Set<String> CONTEXT_KEYS = Set.of(
        "release", "build", "minecraft", "loader", "java", "java_vendor", "os", "arch",
        "gpu_vendor", "gpu_name", "gpu_driver", "graphics_backend",
        "window_width", "window_height", "vsync", "render_distance", "frame_limit",
        "transparency", "phase", "screen", "sprinting", "moving", "focused",
        "heap_used_bytes", "heap_max_bytes", "gc_collections", "gc_collection_millis",
        "diagnostics_dropped", "frames_observed", "eligible_frames_observed");

    public DiagnosticReport {
        java.util.Objects.requireNonNull(id);
        java.util.Objects.requireNonNull(diagnosticSession);
        java.util.Objects.requireNonNull(kind);
        java.util.Objects.requireNonNull(timeline);
        if (kind == Kind.ERROR && (failurePoint == null || failure == null))
            throw new IllegalArgumentException("Error report requires a sanitized failure");
        Map<String, String> safe = new LinkedHashMap<>();
        context.forEach((key, value) -> {
            if (CONTEXT_KEYS.contains(key) && value != null) {
                String text = value.replaceAll("[\\p{Cntrl}]", " ");
                safe.put(key, text.substring(0, Math.min(180, text.length())));
            }
        });
        context = Map.copyOf(safe);
    }

    public String fingerprint() {
        return kind == Kind.ERROR ? failure.fingerprint(failurePoint) : "veiled.client." + kind.name().toLowerCase(java.util.Locale.ROOT);
    }
}

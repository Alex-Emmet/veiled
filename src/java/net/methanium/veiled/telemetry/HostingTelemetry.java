package net.methanium.veiled.telemetry;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import net.methanium.veiled.hosting.transport.TransportMetrics;

/** Process ownership is separate from individual room, pipe and voice endpoint lifetimes. */
public final class HostingTelemetry {
    public enum Component { GUEST_PIPE, HOST_PIPE, GUEST_VOICE, HOST_VOICE, VOICE_INBOX }
    private static long windowStart = System.nanoTime();
    private static final EnumMap<Component, TransportMetrics> METRICS = new EnumMap<>(Component.class);
    static { for (var component : Component.values()) METRICS.put(component, new TransportMetrics()); }
    private HostingTelemetry() {}
    public static TransportMetrics metrics(Component component) { return METRICS.get(component); }
    static List<TelemetryObservation> drain() {
        var incidents = new ArrayList<TelemetryObservation>();
        long now = System.nanoTime(), duration = now - windowStart;
        windowStart = now;
        METRICS.forEach((component, metrics) -> {
            var window = metrics.drain();
            window.queues().forEach((direction, queue) -> {
                var values = new java.util.HashMap<String, Long>(java.util.Map.of(
                    "queued_packets", queue.queuedPackets(), "queued_bytes", queue.queuedBytes(), "failures", queue.failures(),
                    "queue_age_count", queue.ageCount(), "queue_age_sum_nanos", queue.ageSumNanos(), "queue_age_max_nanos", queue.ageMaxNanos(),
                    "writes", queue.writes(), "write_sum_nanos", queue.writeSumNanos(), "written_bytes", queue.writtenBytes(),
                    "window_duration_nanos", duration));
                queue.drops().forEach((drop, count) -> values.put("drop_" + drop.name().toLowerCase(java.util.Locale.ROOT), count));
                incidents.add(TelemetryObservation.info("hosting.transport.queue", java.util.Map.of("transport_component", component.name(),
                    "direction", direction.name()), new TelemetryNumbers(values, java.util.Map.of())));
            });
            window.pipes().forEach((direction, pipe) -> incidents.add(TelemetryObservation.info("hosting.transport.pipe",
                java.util.Map.of("transport_component", component.name(), "direction", direction.name()), new TelemetryNumbers(java.util.Map.of(
                    "writes", pipe.writes(), "write_sum_nanos", pipe.writeSumNanos(), "written_bytes", pipe.writtenBytes(),
                    "write_failures", pipe.writeFailures(), "blocked_max_nanos", pipe.blockedMaxNanos(), "window_duration_nanos", duration), java.util.Map.of()))));
            window.closes().forEach((reason, count) -> {
                if (count != 0) incidents.add(TelemetryObservation.info("hosting.transport.close",
                    java.util.Map.of("transport_component", component.name(), "reason", reason.name()),
                    new TelemetryNumbers(java.util.Map.of("count", count, "window_duration_nanos", duration), java.util.Map.of())));
            });
        });
        return incidents;
    }
}

package net.methanium.veiled.telemetry;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import net.methanium.veiled.hosting.transport.TransportMetrics;

/** Process ownership is separate from individual room, pipe and voice endpoint lifetimes. */
public final class HostingTelemetry {
    public enum Component { GUEST_PIPE, HOST_PIPE, GUEST_VOICE, HOST_VOICE, VOICE_INBOX }
    private static final EnumMap<Component, TransportMetrics> METRICS = new EnumMap<>(Component.class);
    static { for (var component : Component.values()) METRICS.put(component, new TransportMetrics()); }
    private HostingTelemetry() {}
    public static TransportMetrics metrics(Component component) { return METRICS.get(component); }
    static List<TelemetryIncident> drain() {
        var incidents = new ArrayList<TelemetryIncident>();
        METRICS.forEach((component, metrics) -> {
            var values = new java.util.HashMap<>(metrics.drain()); values.put("component", component.name());
            incidents.add(TelemetryIncident.info("hosting.transport.window", values));
        });
        return incidents;
    }
}

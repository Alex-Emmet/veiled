package net.methanium.veiled.telemetry;

import java.util.Map;
import java.util.UUID;

public record TelemetryObservation(UUID id, long unixMillis, String category,
        Map<String, String> context, TelemetryNumbers numbers) implements TelemetryRecord {
    public TelemetryObservation {
        context = Map.copyOf(context);
        TelemetrySchema.validateObservation(id, unixMillis, category, context, numbers);
    }

    @Override public DeliveryPriority priority() { return DeliveryPriority.ROUTINE; }

    public static TelemetryObservation info(String category, Map<String, String> context) {
        return info(category, context, TelemetryNumbers.EMPTY);
    }
    public static TelemetryObservation info(String category, Map<String, String> context, TelemetryNumbers numbers) {
        return new TelemetryObservation(UUID.randomUUID(), System.currentTimeMillis(), category, context, numbers);
    }
}

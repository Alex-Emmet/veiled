package net.methanium.veiled.telemetry;

import java.util.Map;
import java.util.UUID;

public sealed interface TelemetryRecord permits TelemetryIncident, TelemetryObservation, TelemetryOperation {
    UUID id();
    long unixMillis();
    String category();
    Map<String, String> context();
    TelemetryNumbers numbers();
    DeliveryPriority priority();
}

package net.methanium.veiled.telemetry;

import java.util.HashMap;
import java.util.Map;

/** Numeric attributes retain integer precision until SDK serialization. */
public record TelemetryNumbers(Map<String, Long> integers, Map<String, Double> decimals) {
    public static final TelemetryNumbers EMPTY = new TelemetryNumbers(Map.of(), Map.of());

    public TelemetryNumbers {
        integers = Map.copyOf(integers);
        decimals = Map.copyOf(decimals);
        for (var key : integers.keySet()) validateKey(key);
        for (var entry : decimals.entrySet()) {
            validateKey(entry.getKey());
            if (!Double.isFinite(entry.getValue()) || integers.containsKey(entry.getKey()))
                throw new IllegalArgumentException("Invalid numeric measurement");
        }
    }

    private static void validateKey(String key) {
        if (!key.matches("[A-Za-z0-9_.-]{1,80}")) throw new IllegalArgumentException("Invalid measurement key");
    }

    public Map<String, Object> attributes() {
        var values = new HashMap<String, Object>();
        values.putAll(integers);
        values.putAll(decimals);
        return Map.copyOf(values);
    }
}

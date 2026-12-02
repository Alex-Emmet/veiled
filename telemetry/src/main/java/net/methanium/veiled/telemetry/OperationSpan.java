package net.methanium.veiled.telemetry;

import java.util.Objects;

public record OperationSpan(TraceLink trace, String stage, long startOffsetNanos, long durationNanos,
        OperationOutcome outcome, TelemetryNumbers numbers) {
    public OperationSpan {
        Objects.requireNonNull(trace);
        Objects.requireNonNull(outcome);
        Objects.requireNonNull(numbers);
        if (stage == null || !stage.matches("[A-Z_]{1,80}") || startOffsetNanos < 0 || durationNanos < 0)
            throw new IllegalArgumentException("Invalid operation span");
        Math.addExact(startOffsetNanos, durationNanos);
    }
}

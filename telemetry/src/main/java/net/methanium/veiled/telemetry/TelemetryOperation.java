package net.methanium.veiled.telemetry;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record TelemetryOperation(UUID id, long unixMillis, String category, Map<String, String> context,
        TelemetryNumbers numbers, TraceLink trace, long durationNanos, OperationOutcome outcome,
        List<OperationSpan> spans) implements TelemetryRecord {
    public TelemetryOperation {
        context = Map.copyOf(context);
        spans = List.copyOf(spans);
        Objects.requireNonNull(trace);
        Objects.requireNonNull(outcome);
        new OperationTiming(unixMillis, durationNanos);
        TelemetrySchema.validateOperation(id, unixMillis, category, context, numbers);
        if (spans.size() > 256) throw new IllegalArgumentException("Too many operation spans");
        var identities = new HashMap<String, OperationSpan>();
        for (var span : spans) {
            if (!span.trace().traceId().equals(trace.traceId()) || span.trace().spanId().equals(trace.spanId())
                    || identities.putIfAbsent(span.trace().spanId(), span) != null)
                throw new IllegalArgumentException("Invalid span identity");
        }
        for (var span : spans) {
            var parents = new HashSet<String>();
            var child = span;
            for (;;) {
                long end = child.startOffsetNanos() + child.durationNanos();
                String parentId = child.trace().parentSpanId();
                if (trace.spanId().equals(parentId)) {
                    if (end > durationNanos) throw new IllegalArgumentException("Span exceeds operation duration");
                    break;
                }
                var parent = identities.get(parentId);
                if (parent == null || !parents.add(parentId) || child.startOffsetNanos() < parent.startOffsetNanos()
                        || end > parent.startOffsetNanos() + parent.durationNanos())
                    throw new IllegalArgumentException("Invalid operation span parent");
                child = parent;
            }
        }
    }

    @Override public DeliveryPriority priority() { return DeliveryPriority.ROUTINE; }
}

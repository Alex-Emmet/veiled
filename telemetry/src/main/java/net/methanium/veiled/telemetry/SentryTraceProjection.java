package net.methanium.veiled.telemetry;

import io.sentry.SentryEvent;
import io.sentry.SpanContext;
import io.sentry.SpanId;
import io.sentry.SpanStatus;
import io.sentry.TracesSamplingDecision;
import io.sentry.protocol.SentryId;
import io.sentry.protocol.SentrySpan;
import io.sentry.protocol.SentryTransaction;
import io.sentry.protocol.TransactionInfo;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class SentryTraceProjection {
    private SentryTraceProjection() { }

    static void attach(SentryEvent event, TraceLink trace) {
        if (trace != null) event.getContexts().setTrace(context(trace, "veiled.diagnostic"));
    }

    static SentryTransaction transaction(TelemetryOperation operation) {
        var timing = new OperationTiming(operation.unixMillis(), operation.durationNanos());
        long started = timing.startEpochNanos();
        var spans = operation.spans().stream().map(span -> new SentrySpan(
            seconds(started + span.startOffsetNanos()), seconds(started + span.startOffsetNanos() + span.durationNanos()),
            new SentryId(span.trace().traceId()), new SpanId(span.trace().spanId()), parent(span.trace()),
            span.stage().toLowerCase(Locale.ROOT), null, status(span.outcome()), "manual", Map.of(), Map.of(),
            data(span.numbers(), span.outcome()))).toList();
        String stage = operation.context().get("stage");
        String name = stage == null ? operation.category() : operation.category() + "." + stage.toLowerCase(Locale.ROOT);
        var wire = new SentryTransaction(name, seconds(started), seconds(timing.endEpochNanos()), spans, Map.of(), new TransactionInfo("custom"));
        wire.setEventId(new SentryId(operation.id()));
        var trace = context(operation.trace(), operation.category());
        trace.setStatus(status(operation.outcome()));
        data(operation.numbers(), operation.outcome()).forEach(trace::setData);
        wire.getContexts().setTrace(trace);
        return wire;
    }

    private static Map<String, Object> data(TelemetryNumbers numbers, OperationOutcome outcome) {
        var data = new HashMap<String, Object>(numbers.attributes());
        data.put("outcome", outcome.name());
        return data;
    }

    private static SpanContext context(TraceLink trace, String operation) {
        return new SpanContext(new SentryId(trace.traceId()), new SpanId(trace.spanId()),
            operation, parent(trace), new TracesSamplingDecision(true));
    }

    private static SpanId parent(TraceLink trace) {
        return trace.parentSpanId() == null ? null : new SpanId(trace.parentSpanId());
    }

    private static double seconds(long nanos) { return nanos / 1_000_000_000.0; }

    private static SpanStatus status(OperationOutcome outcome) {
        return switch (outcome) {
            case COMPLETED -> SpanStatus.OK;
            case FAILED -> SpanStatus.INTERNAL_ERROR;
            case TIMED_OUT -> SpanStatus.DEADLINE_EXCEEDED;
            case CANCELLED, STALE -> SpanStatus.CANCELLED;
        };
    }
}

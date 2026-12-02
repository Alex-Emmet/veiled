package net.methanium.veiled.client.diagnostics;

import net.methanium.veiled.client.session.*;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.debug.client.*;
import net.methanium.veiled.telemetry.TelemetryHub;
import net.methanium.veiled.telemetry.TelemetryOperation;
import net.methanium.veiled.telemetry.OperationOutcome;
import net.methanium.veiled.telemetry.TraceLink;

final class ClientDiagnosticObservation {
    private static final int FRAME_CAPACITY = 2048;
    private static final int SPAN_CAPACITY = 2048;
    private static final long SLOW_FRAME_NANOS = 50_000_000L;
    private static final Map<String, Set<String>> UI_OPEN_ATTRIBUTES = Map.of(
        "requested_surface", Set.of("book", "inventory", "shop", "setup"),
        "content_source", Set.of("cached", "pending"),
        "background_source", Set.of("fallback", "custom", "paper", "unknown"),
        "end_reason", Set.of("ready", "user_cancelled", "superseded", "scope_changed", "rejected", "timed_out", "failed"));
    private static final Set<String> UI_OPEN_METRICS = Set.of("input_to_request_nanos", "input_to_response_nanos",
        "input_to_screen_nanos", "input_to_background_nanos", "input_to_content_nanos", "input_to_menu_nanos",
        "request_to_response_nanos", "background_to_content_nanos");

    record Observation(ClientFlightRecorder recorder, UiHistory history) {
        Observation() { this(new ClientFlightRecorder(FRAME_CAPACITY, SPAN_CAPACITY, SLOW_FRAME_NANOS, 3.0), new UiHistory()); }
    }

    private volatile Observation observation = new Observation();

    Observation current() { return observation; }
    void reset() { observation = new Observation(); }

    static final class WorkToken {
        final Observation observation;
        final long startedNanos;
        final long startedUnixMillis;
        private final AtomicBoolean finished = new AtomicBoolean();
        private final AtomicBoolean errorRecorded = new AtomicBoolean();
        final UUID operationId;
        final UUID parentOperationId;
        final net.methanium.veiled.client.session.ClientRoomSession.Token connection;
        final Map<String, String> context;
        final TraceLink trace;
        final long anchorNanos;
        final long anchorUnixMillis;

        WorkToken(Observation observation, net.methanium.veiled.client.session.ClientRoomSession.Token connection,
                Map<String, String> context, UUID operationId, WorkToken parent, UiOpenTimings.Start start) {
            this.observation = observation;
            startedNanos = start.monotonicNanos();
            anchorNanos = parent == null ? startedNanos : parent.anchorNanos;
            anchorUnixMillis = parent == null ? start.unixMillis() : parent.anchorUnixMillis;
            startedUnixMillis = anchorUnixMillis + (startedNanos - anchorNanos) / 1_000_000;
            this.connection = connection;
            this.context = Map.copyOf(context);
            this.operationId = operationId;
            parentOperationId = parent == null ? null : parent.operationId;
            trace = parent == null ? TraceLink.root() : parent.trace.child();
        }

        boolean recordError() { return errorRecorded.compareAndSet(false, true); }

        Map<String, String> context() {
            var values = new HashMap<>(context);
            values.put("operation_id", operationId.toString());
            if (parentOperationId != null) values.put("parent_operation_id", parentOperationId.toString());
            values.put("connection_generation", Long.toString(connection.generation()));
            values.put("work_origin", connection.equals(net.methanium.veiled.client.session.ClientRoomSession.token())
                ? "current" : "stale_connection");
            return Map.copyOf(values);
        }
    }

    WorkToken begin(Observation observed, UUID operationId, UiOpenTimings.Start start, Map<String, String> context) {
        return new WorkToken(observed, net.methanium.veiled.client.session.ClientRoomSession.token(), context, Objects.requireNonNull(operationId), null, start);
    }
    WorkToken begin(WorkToken parent) {
        return new WorkToken(parent.observation, parent.connection, parent.context, UUID.randomUUID(), parent, UiOpenTimings.captureStart());
    }

    static void completeWork(DiagnosticStage stage, WorkToken work, long units, WorkOutcome outcome,
            DiagnosticFailurePoint point, Throwable failure, Map<String, String> attributes, Map<String, Long> measurements, ClientFrameDiagnostics frames, AtomicLong dropped, Runnable recordError) {
        if (units < 0 || outcome == null || outcome.recordsFailure() && point == null)
            throw new IllegalArgumentException("Invalid work completion");
        if (work == null || stage == null || !work.finished.compareAndSet(false, true)) return;
        try {
            if (failure != null && outcome.recordsFailure()) recordError.run();
            long duration = System.nanoTime() - work.startedNanos;
            work.observation.recorder().span(stage, work.startedNanos, duration, units);
            if (frames != null) frames.recordStage(stage, duration, units);
            var values = new HashMap<>(work.context());
            attributes.forEach((key, value) -> {
                if (!UI_OPEN_ATTRIBUTES.getOrDefault(key, Set.of()).contains(value)) throw new IllegalArgumentException("Unknown UI diagnostic attribute");
                values.put(key, value);
            });
            values.put("stage", stage.name());
            boolean stale = !work.connection.equals(ClientRoomSession.token()) && outcome == WorkOutcome.COMPLETED;
            OperationOutcome recorded = stale ? OperationOutcome.STALE : OperationOutcome.valueOf(outcome.name());
            var longs = new HashMap<String, Long>();
            measurements.forEach((key, value) -> {
                if (!(stage == DiagnosticStage.UI_OPEN && UI_OPEN_METRICS.contains(key)
                        || stage == DiagnosticStage.RECAP_DECODE && Set.of("queue_wait_nanos", "assembly_nanos", "execution_nanos").contains(key))
                        || value == null || value < 0) throw new IllegalArgumentException("Invalid UI diagnostic duration");
                longs.put(key, value);
            });
            longs.put("units", units);
            var numbers = new net.methanium.veiled.telemetry.TelemetryNumbers(longs, Map.of());
            if (!TelemetryHub.submit(new TelemetryOperation(work.operationId, work.startedUnixMillis, "client.operation", values, numbers,
                    work.trace, duration, recorded, List.of())))
                dropped.incrementAndGet();
        }
        catch (RuntimeException | LinkageError ignored) { dropped.incrementAndGet(); }
    }

}

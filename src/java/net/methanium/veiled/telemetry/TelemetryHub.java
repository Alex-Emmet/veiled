package net.methanium.veiled.telemetry;

import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceSnapshot;
import net.methanium.veiled.debug.performance.PerformanceStage;
import java.nio.file.Path;
import java.util.*;

/** Process-level adapter. Integrated servers share this owner with the client. */
public final class TelemetryHub {
    private static volatile TelemetryPolicy policy = new TelemetryPolicy("", "veiled@unknown+development", "development", false, TelemetryLimits.defaults());
    private static volatile TelemetryRuntime runtime;
    private static volatile boolean configurationFailed;
    private static CloseAttempt closeAttempt;
    private static volatile java.util.function.Supplier<java.util.concurrent.CompletableFuture<String>> evidenceDrain =
        () -> java.util.concurrent.CompletableFuture.completedFuture("No client producer.");
    private static volatile java.util.function.Supplier<TelemetryObservation> clientHealth;
    private static final Map<String, java.util.function.Supplier<TelemetryObservation>> serverHealth = new HashMap<>();
    private static long sequence, windowStart = System.nanoTime();
    private TelemetryHub() {}
    public static List<TelemetryIncident.Frame> watchdogFrames(Thread thread) {
        var frames = new ArrayList<TelemetryIncident.Frame>();
        for (var frame : thread.getStackTrace()) {
            String file = frame.getFileName();
            if (file == null || !file.matches("[A-Za-z0-9_.$-]{1,120}\\.(java|kt)")) file = "";
            frames.add(new TelemetryIncident.Frame(frame.getClassName(), frame.getMethodName(), file, frame.getLineNumber()));
            if (frames.size() == 32) break;
        }
        Collections.reverse(frames);
        return frames;
    }
    public static synchronized void initialize() {
        if (runtime != null) return;
        try { policy = TelemetryBuild.fromGameResource(); }
        catch (Exception | LinkageError failure) { configurationFailed = true; }
        try {
            runtime = new TelemetryRuntime(policy, Path.of(".veiled", "telemetry-outbox"), null, ignored -> close());
            runtime.windowSource(TelemetryHub::drainWindows);
            Runtime.getRuntime().addShutdownHook(new Thread(TelemetryHub::close, "veiled-telemetry-shutdown"));
        } catch (RuntimeException | LinkageError failure) { configurationFailed = true; }
    }
    public static TelemetryPolicy policy() { return policy; }
    public static TelemetryRuntime runtime() { return runtime; }
    public static boolean submit(TelemetryRecord incident) {
        var owner = runtime;
        return owner != null && owner.submit(incident);
    }
    public static void schemaRejected() {
        var owner = runtime;
        if (owner != null) owner.schemaRejected();
    }
    public static void reportFailure(String category, CaptureOrigin origin, Map<String, String> context, Throwable failure, TraceLink trace) {
        var owner = runtime;
        if (owner != null) owner.reportFailure(category, origin, context, failure, trace);
    }
    public static TelemetryRuntime.Submission submitPersisted(TelemetryIncident incident) {
        var owner = runtime;
        return owner == null ? new TelemetryRuntime.Submission(false, java.util.concurrent.CompletableFuture.completedFuture(false))
            : owner.submitPersisted(incident);
    }
    public static void registerThread(Thread thread, String role) {
        var owner = runtime;
        if (owner == null) return;
        try { owner.registerThread(thread, role); } catch (RuntimeException | LinkageError ignored) { }
    }
    public static void unregisterThread(Thread thread) {
        var owner = runtime;
        if (owner != null) owner.unregisterThread(thread);
    }
    public static void evidenceDrain(java.util.function.Supplier<java.util.concurrent.CompletableFuture<String>> drain) {
        evidenceDrain = java.util.Objects.requireNonNull(drain);
    }
    public static void clientHealth(java.util.function.Supplier<TelemetryObservation> source) { clientHealth = source; }
    public static void serverHealth(String id, java.util.function.Supplier<TelemetryObservation> source) {
        synchronized (serverHealth) {
            if (source == null) serverHealth.remove(id);
            else if (serverHealth.size() < 8) serverHealth.put(id, source);
        }
    }

    public static synchronized ShutdownDeadline activeCloseDeadline() {
        return closeAttempt == null ? null : closeAttempt.deadline();
    }

    public static synchronized CloseAttempt requestClose() {
        if (closeAttempt == null) closeAttempt = new CloseAttempt(ShutdownDeadline.afterMillis(policy.limits().shutdownMillis(), System::nanoTime));
        return closeAttempt;
    }

    public static void finishClose(CloseAttempt attempt) {
        synchronized (TelemetryHub.class) {
            if (attempt != closeAttempt) throw new IllegalArgumentException("Unknown process close attempt");
        }
        attempt.finish(runtime);
    }

    public static void close() {
        var attempt = requestClose();
        if (attempt.claimFallback()) {
            try { evidenceDrain.get(); }
            catch (RuntimeException | LinkageError ignored) { }
        }
        finishClose(attempt);
    }
    public static TelemetryStatus status() {
        var owner = runtime;
        if (configurationFailed || owner == null) return new TelemetryStatus("CONFIGURATION_FAILED", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, "INVALID_BUILD_CONFIGURATION");
        return owner.status();
    }
    private static List<TelemetryRecord> drainWindows() {
        long end = System.nanoTime(), start = windowStart; windowStart = end; long current = ++sequence;
        var windows = PerformanceRegistry.shared.drainWindows();
        var result = new ArrayList<TelemetryRecord>();
        append(result, "execution", windows.execution(), start, end, current);
        append(result, "queue_wait", windows.queueWait(), start, end, current);
        append(result, "wall", windows.wall(), start, end, current);
        append(result, "apply_wait", windows.applyWait(), start, end, current);
        append(result, "result_age", windows.resultAge(), start, end, current);
        windows.counters().forEach((counter, count) -> {
            if (count != 0) result.add(TelemetryObservation.info("performance.counter.window", Map.of("counter", counter.name()),
                new TelemetryNumbers(Map.of("count", count, "sequence", current, "window_duration_nanos", end - start), Map.of())));
        });
        windows.gauges().forEach((gauge, value) -> result.add(TelemetryObservation.info("performance.gauge", Map.of("gauge", gauge.name()),
            new TelemetryNumbers(Map.of("value", value, "sampled_unix_ms", windows.sampledUnixMillis()), Map.of()))));
        result.addAll(HostingTelemetry.drain());
        result.addAll(net.methanium.veiled.infrastructure.voice.VoiceTelemetry.drain());
        result.addAll(net.methanium.veiled.server.match.MovementCorrectionWindows.drain());
        var completed = PerformanceRegistry.shared.drainCompletedOperations();
        for (var startup : completed.startups()) {
            var numbers = new HashMap<String, Long>();
            numbers.put("operation_ns", startup.wallDurationNanos());
            numbers.put("map_revision", startup.mapRevision()); numbers.put("participants", (long) startup.participants());
            startup.counters().forEach((key, value) -> {
                if (key.matches("[A-Za-z][A-Za-z0-9_]{0,63}")) numbers.put("counter_" + key, value);
            });
            var spans = startup.spans().stream().map(span -> new OperationSpan(trace(span.identity()),
                span.stage().name(), span.startOffsetNanos(), span.wallDurationNanos(),
                OperationOutcome.valueOf(span.outcome().name()), TelemetryNumbers.EMPTY)).toList();
            numbers.put("omitted_spans", startup.omittedSpans());
            result.add(new TelemetryOperation(startup.identity().operationId(), startup.startedUnixMillis(), "server.startup.operation",
                Map.of("operation_id", startup.identity().operationId().toString(), "match_id", startup.matchId().toString(),
                    "coverage", startup.omittedSpans() == 0 ? "complete" : "incomplete"), new TelemetryNumbers(numbers, Map.of()),
                trace(startup.identity()), startup.wallDurationNanos(), OperationOutcome.valueOf(startup.outcome().name()), spans));
        }
        for (var publication : completed.publications()) {
            var numbers = new HashMap<String, Long>();
            numbers.put("map_revision", publication.revision());
            if (publication.report() != null) {
                var report = publication.report();
                numbers.put("capture_ns", report.captureWallNanos());
                numbers.put("queue_wait_ns", report.workerQueueNanos());
                numbers.put("acoustic_execution_ns", report.acousticCompilationNanos());
                numbers.put("navigation_execution_ns", report.navigationCompilationNanos());
                numbers.put("captured_sections", report.capturedSections());
                numbers.put("reused_sections", report.reusedSections());
                numbers.put("navigation_artifact_bytes", report.navigationArtifactBytes());
            }
            result.add(new TelemetryOperation(publication.identity().operationId(), publication.startedUnixMillis(), "server.publication.operation",
                Map.of("operation_id", publication.identity().operationId().toString()), new TelemetryNumbers(numbers, Map.of()),
                trace(publication.identity()), publication.durationNanos(), OperationOutcome.valueOf(publication.outcome().name()), List.of()));
        }
        List<java.util.function.Supplier<TelemetryObservation>> servers;
        synchronized (serverHealth) { servers = List.copyOf(serverHealth.values()); }
        servers.forEach(server -> result.add(server.get()));
        var client = clientHealth;
        if (client != null) result.add(client.get());
        return result;
    }
    private static TraceLink trace(net.methanium.veiled.debug.performance.ObservedOperationIdentity identity) {
        return new TraceLink(identity.traceId(), identity.spanId(), identity.parentSpanId());
    }
    private static void append(List<TelemetryRecord> result, String domain,
            Map<PerformanceStage, PerformanceSnapshot.Metric> metrics, long start, long end, long sequence) {
        metrics.forEach((stage, metric) -> {
            if (metric.count() == 0) return;
            var numbers = new HashMap<String, Long>(Map.of("start_nanos", start, "end_nanos", end, "sequence", sequence,
                "count", metric.count(), "sum_nanos", metric.totalNanos(), "maximum_nanos", metric.maximumNanos()));
            for (int i = 0; i < metric.histogram().size(); i++) numbers.put("duration_bucket_" + i, metric.histogram().get(i));
            result.add(TelemetryObservation.info("performance.window", Map.of(
                "scope", "process_shared", "domain", domain, "stage", stage.name(), "histogram_schema", "log2_ns_v1"),
                new TelemetryNumbers(numbers, Map.of())));
        });
    }
}

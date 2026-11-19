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
    private static final java.util.concurrent.atomic.AtomicBoolean closing = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.CountDownLatch closeFinished = new java.util.concurrent.CountDownLatch(1);
    private static volatile java.util.function.Supplier<java.util.concurrent.CompletableFuture<String>> evidenceDrain =
        () -> java.util.concurrent.CompletableFuture.completedFuture("No client producer.");
    private static volatile java.util.function.Supplier<TelemetryIncident> clientHealth;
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
            runtime = new TelemetryRuntime(policy, Path.of(".veiled", "telemetry-outbox"));
            runtime.windowSource(TelemetryHub::drainWindows);
            Runtime.getRuntime().addShutdownHook(new Thread(TelemetryHub::close, "veiled-telemetry-shutdown"));
        } catch (RuntimeException | LinkageError failure) { configurationFailed = true; }
    }
    public static TelemetryPolicy policy() { return policy; }
    public static TelemetryRuntime runtime() { return runtime; }
    public static boolean submit(TelemetryIncident incident) {
        var owner = runtime;
        return owner != null && owner.submit(incident);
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
    public static void clientHealth(java.util.function.Supplier<TelemetryIncident> source) { clientHealth = source; }
    public static void close() {
        if (!closing.compareAndSet(false, true)) {
            try { closeFinished.await(policy.limits().shutdownMillis(), java.util.concurrent.TimeUnit.MILLISECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            return;
        }
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(policy.limits().shutdownMillis());
        try {
            try { evidenceDrain.get().get(policy.limits().shutdownMillis(), java.util.concurrent.TimeUnit.MILLISECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | RuntimeException | LinkageError ignored) { }
            var owner = runtime;
            if (owner != null) owner.close(Math.max(0, java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
        } finally { closeFinished.countDown(); }
    }
    public static TelemetryStatus status() {
        var owner = runtime;
        if (configurationFailed || owner == null) return new TelemetryStatus("CONFIGURATION_FAILED", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, "INVALID_BUILD_CONFIGURATION");
        return owner.status();
    }
    private static List<TelemetryIncident> drainWindows() {
        long end = System.nanoTime(), start = windowStart; windowStart = end; long current = ++sequence;
        var windows = PerformanceRegistry.shared.drainWindows();
        var result = new ArrayList<TelemetryIncident>();
        append(result, "execution", windows.execution(), start, end, current);
        append(result, "queue_wait", windows.queueWait(), start, end, current);
        append(result, "wall", windows.wall(), start, end, current);
        append(result, "apply_wait", windows.applyWait(), start, end, current);
        append(result, "result_age", windows.resultAge(), start, end, current);
        windows.counters().forEach((counter, count) -> {
            if (count != 0) result.add(TelemetryIncident.info("performance.counter.window", Map.of("counter", counter.name()),
                new TelemetryNumbers(Map.of("count", count, "sequence", current, "window_duration_nanos", end - start), Map.of())));
        });
        windows.gauges().forEach((gauge, value) -> result.add(TelemetryIncident.info("performance.gauge", Map.of("gauge", gauge.name()),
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
            byte[] spans = new com.google.gson.Gson().toJson(startup.spans()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            result.add(new TelemetryIncident(UUID.randomUUID(), System.currentTimeMillis(), "server.startup.operation", TelemetryIncident.Level.INFO,
                Map.of("operation_id", startup.matchId().toString(), "match_id", startup.matchId().toString(),
                    "outcome", startup.success() ? "completed" : "unsuccessful"), new TelemetryNumbers(numbers, Map.of()), List.of(), List.of(), spans));
        }
        for (var publication : completed.publications()) {
            result.add(TelemetryIncident.info("server.publication.operation", Map.of("map_id", publication.mapId(), "outcome", "committed"),
                new TelemetryNumbers(Map.of("map_revision", publication.revision(), "operation_ns", publication.publicationWallNanos(),
                    "capture_ns", publication.captureWallNanos(), "queue_wait_ns", publication.workerQueueNanos(),
                    "acoustic_execution_ns", publication.acousticCompilationNanos(), "navigation_execution_ns", publication.navigationCompilationNanos(),
                    "captured_sections", publication.capturedSections(), "reused_sections", publication.reusedSections(),
                    "navigation_artifact_bytes", publication.navigationArtifactBytes()), Map.of())));
        }
        var client = clientHealth;
        if (client != null) result.add(client.get());
        return result;
    }
    private static void append(List<TelemetryIncident> result, String domain,
            Map<PerformanceStage, PerformanceSnapshot.Metric> metrics, long start, long end, long sequence) {
        metrics.forEach((stage, metric) -> {
            if (metric.count() == 0) return;
            var numbers = new HashMap<String, Long>(Map.of("start_nanos", start, "end_nanos", end, "sequence", sequence,
                "count", metric.count(), "sum_nanos", metric.totalNanos(), "maximum_nanos", metric.maximumNanos()));
            for (int i = 0; i < metric.histogram().size(); i++) numbers.put("duration_bucket_" + i, metric.histogram().get(i));
            result.add(TelemetryIncident.info("performance.window", Map.of(
                "scope", "process_shared", "domain", domain, "stage", stage.name(), "histogram_schema", "log2_ns_v1"),
                new TelemetryNumbers(numbers, Map.of())));
        });
    }
}

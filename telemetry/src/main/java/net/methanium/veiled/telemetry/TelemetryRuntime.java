package net.methanium.veiled.telemetry;

import io.sentry.*;
import io.sentry.protocol.*;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/** The collector owns SDK projection; HTTP and profile processing have independent workers. */
public final class TelemetryRuntime implements AutoCloseable {
    private final TelemetryPolicy policy;
    private final Path directory;
    private final InMemoryTelemetryTransport inMemory;
    private final ArrayBlockingQueue<TelemetryIncident> queue;
    private final java.util.concurrent.ConcurrentHashMap<UUID, java.util.concurrent.CompletableFuture<Boolean>> receipts = new java.util.concurrent.ConcurrentHashMap<>();
    public record Submission(boolean admitted, java.util.concurrent.CompletableFuture<Boolean> persisted) {}
    record PersistenceReceipt(java.util.concurrent.CompletableFuture<Boolean> completion) {}
    private final Thread worker;
    private final AtomicLong admitted = new AtomicLong(), rejected = new AtomicLong();
    private final AtomicLong sdkDiscarded = new AtomicLong();
    private final AtomicLong lostBeforeExport = new AtomicLong();
    private Scopes scopes;
    private final String processId = UUID.randomUUID().toString();
    private final String launchRunId;
    private final long wallAnchorMillis = System.currentTimeMillis(), monotonicAnchorNanos = System.nanoTime();
    private volatile boolean accepting = true;
    private boolean terminalAdmitted;
    private volatile String state = "COLLECTING", failure = "";
    private volatile DurableTransport transport;
    private volatile Supplier<List<TelemetryIncident>> windowSource = List::of;
    private final java.util.concurrent.ConcurrentHashMap<Long, String> threadRoles = new java.util.concurrent.ConcurrentHashMap<>();
    private long previousHealthNanos = System.nanoTime(), previousCpuNanos = -1, previousGcCount, previousGcMillis;
    private boolean healthBaseline;

    public TelemetryRuntime(TelemetryPolicy policy, Path directory) {
        this(policy, directory, null);
    }
    public TelemetryRuntime(TelemetryPolicy policy, Path directory, InMemoryTelemetryTransport inMemory) {
        this.policy = Objects.requireNonNull(policy); this.directory = Objects.requireNonNull(directory);
        this.inMemory = inMemory;
        String suppliedRun = System.getProperty("veiled.telemetry.run_id", "");
        String validRun = "";
        try {
            if (suppliedRun.length() == 36 && UUID.fromString(suppliedRun).toString().equalsIgnoreCase(suppliedRun))
                validRun = suppliedRun.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ignored) { }
        launchRunId = validRun;
        queue = new ArrayBlockingQueue<>(Math.addExact(policy.limits().queueItems(), 1));
        worker = new Thread(this::run, "veiled-telemetry"); worker.setDaemon(true); worker.start();
    }
    public boolean submit(TelemetryIncident incident) {
        try {
            synchronized (queue) {
                Objects.requireNonNull(incident);
                boolean terminal = incident.category().equals("client.error") && "CLIENT_CRASH".equals(incident.context().get("failure_point"));
                if (accepting && (queue.size() < policy.limits().queueItems() || terminal && !terminalAdmitted) && queue.offer(incident)) {
                    if (terminal) terminalAdmitted = true;
                    admitted.incrementAndGet(); return true;
                }
            }
        } catch (RuntimeException | LinkageError ignored) { }
        rejected.incrementAndGet(); return false;
    }
    /** A true receipt means the envelope and its directory entry passed the persistence barriers, not HTTP delivery. */
    public Submission submitPersisted(TelemetryIncident incident) {
        synchronized (queue) {
            var receipt = new java.util.concurrent.CompletableFuture<Boolean>();
            if (receipts.putIfAbsent(incident.id(), receipt) != null) return new Submission(false,
                java.util.concurrent.CompletableFuture.completedFuture(false));
            boolean admitted = submit(incident);
            if (!admitted) { receipts.remove(incident.id(), receipt); receipt.complete(false); }
            return new Submission(admitted, receipt);
        }
    }
    public void windowSource(Supplier<List<TelemetryIncident>> source) { windowSource = Objects.requireNonNull(source); }
    public void registerThread(Thread thread, String role) {
        if (!Set.of("render", "server", "world", "voice", "bootstrap").contains(role))
            throw new IllegalArgumentException("Unknown thread role");
        threadRoles.put(thread.threadId(), role);
    }
    public void unregisterThread(Thread thread) { threadRoles.remove(thread.threadId()); }
    public TelemetryStatus status() {
        var current = transport;
        return current == null ? new TelemetryStatus(state, admitted.get(), rejected.get(), 0, 0, 0, 0,
            lostBeforeExport.get() + (inMemory == null ? 0 : inMemory.dropped()), 0, 0, 0, 0, 0, failure,
            inMemory == null ? "UNINITIALIZED" : "IN_MEMORY", 0, 0)
            : statusWithLoss(current.status(admitted.get(), rejected.get(), state, failure));
    }
    private TelemetryStatus statusWithLoss(TelemetryStatus value) {
        return new TelemetryStatus(value.state(), value.admitted(), value.rejected(), value.persisted(), value.attempted(),
            value.accepted(), value.retries(), value.lost() + lostBeforeExport.get(), value.storageFailures(), value.pendingItems(),
            value.pendingBytes(), value.lastAttemptMillis(), value.lastAcceptedMillis(), value.lastFailure(), value.storageState(),
            value.memoryPendingItems(), value.backoffUntilMillis());
    }
    private void run() {
        SentryClient client = null;
        RollingProfile profile = null;
        var profiler = java.util.concurrent.Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("veiled-telemetry-profile").factory());
        java.util.concurrent.Future<TelemetryIncident> summary = null;
        try {
            {
                var options = new SentryOptions();
                options.setDsn(policy.dsn().isEmpty() ? "https://public@example.invalid/1" : policy.dsn()); options.setRelease(policy.release()); options.setEnvironment(policy.environment());
                options.getIntegrations().clear(); options.getEventProcessors().clear();
                options.setEnableExternalConfiguration(false); options.setEnableUncaughtExceptionHandler(false);
                options.setEnableShutdownHook(false); options.setEnableAutoSessionTracking(false);
                options.getDataCollection().setUserInfo(false); options.getDataCollection().setFilePaths(false);
                options.setAttachThreads(false); options.setAttachStacktrace(false); options.setAttachServerName(false);
                options.setSendModules(false); options.setSendClientReports(false); options.setSdkVersion(null);
                options.setSampleRate(1.0); options.setTracesSampleRate(1.0); options.setEnableBackpressureHandling(false);
                options.getLogs().setEnabled(true); options.getMetrics().setEnabled(true);
                options.setOnDiscard((reason, category, count) -> sdkDiscarded.addAndGet(count));
                options.getMetrics().setBeforeSend((metric, hint) -> metric.getName().startsWith("veiled.") ? metric : null);
                options.setBeforeSendTransaction((transaction, hint) -> {
                    transaction.setRelease(policy.release()); transaction.setEnvironment(policy.environment()); transaction.setPlatform("java");
                    return transaction;
                });
                options.setTransportFactory((configured, request) -> inMemory != null ? inMemory.create(configured.getSerializer())
                    : (transport = new DurableTransport(configured, request, directory, policy)));
                client = new SentryClient(options);
                scopes = new Scopes(new Scope(options), new Scope(options), new Scope(options), "veiled.private-playtest");
                scopes.bindClient(client);
            }
            if (policy.dsn().isEmpty() && inMemory == null) state = "LOCAL_ONLY";
            // Test captures are deterministic and cannot start a recording or touch the filesystem.
            if (inMemory == null) {
                try { profile = new RollingProfile(directory, policy.limits()); }
                catch (Exception | LinkageError unavailable) { failure = "PROFILE_UNAVAILABLE"; }
            }
            long next = System.nanoTime();
            while (accepting || !queue.isEmpty()) {
                if (summary != null && summary.isDone()) {
                    try { capture(client, summary.get()); }
                    catch (java.util.concurrent.ExecutionException failed) { failure = "PROFILE_SUMMARY_FAILED"; }
                    summary = null;
                }
                long now = System.nanoTime();
                if (accepting && now >= next) {
                    try { capture(client, health()); } catch (RuntimeException | LinkageError ignored) { failure = "HEALTH_EXPORT_FAILED"; }
                    if (profile != null && summary == null) {
                        var recording = profile;
                        var roles = Map.copyOf(threadRoles);
                        summary = profiler.submit(() -> recording.summary(roles));
                    }
                    try { for (var incident : windowSource.get()) capture(client, incident); }
                    catch (RuntimeException | LinkageError ignored) { failure = "WINDOW_EXPORT_FAILED"; }
                    next = now + TimeUnit.MILLISECONDS.toNanos(policy.limits().intervalMillis());
                }
                var incident = queue.poll(250, TimeUnit.MILLISECONDS);
                if (incident != null) capture(client, incident);
                if (accepting && transport != null) transport.retryOne();
            }
            try { for (var incident : windowSource.get()) capture(client, incident); }
            catch (RuntimeException | LinkageError ignored) { failure = "WINDOW_EXPORT_FAILED"; }
        } catch (Exception | LinkageError problem) {
            state = "CONFIGURATION_FAILED"; failure = "INITIALIZATION_OR_WORKER_FAILED";
        } finally {
            synchronized (queue) {
                accepting = false;
                lostBeforeExport.addAndGet(queue.size());
                queue.clear();
                receipts.values().forEach(receipt -> receipt.complete(false)); receipts.clear();
            }
            profiler.close();
            if (summary != null) {
                try { capture(client, summary.get()); }
                catch (java.util.concurrent.ExecutionException | java.util.concurrent.CancellationException failed) { failure = "PROFILE_SUMMARY_FAILED"; }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); lostBeforeExport.incrementAndGet(); }
            }
            if (profile != null) {
                try { profile.close(); } catch (RuntimeException | LinkageError ignored) { failure = "PROFILE_CLOSE_FAILED"; }
            }
            if (client != null) {
                SentryClient closing = client;
                Thread closer = new Thread(() -> closing.close(false), "veiled-telemetry-close");
                closer.setDaemon(true); closer.start();
                try { closer.join(); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); failure = "CLOSE_INTERRUPTED"; }
            }
            if (!state.equals("CONFIGURATION_FAILED") && !state.equals("DRAIN_INCOMPLETE")) {
                state = transport != null && transport.status(0, 0, "", "").pendingItems() > 0 ? "CLOSED_WITH_PENDING" : "CLOSED";
            }
        }
    }
    private TelemetryIncident health() {
        var memory = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long now = System.nanoTime();
        long gcCount = 0, gcMillis = 0;
        for (var gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += Math.max(0, gc.getCollectionCount()); gcMillis += Math.max(0, gc.getCollectionTime());
        }
        var values = new HashMap<String, Long>(Map.of(
            "heap_used_bytes", memory.getUsed(), "heap_max_bytes", memory.getMax(),
            "threads", (long) ManagementFactory.getThreadMXBean().getThreadCount(),
            "uptime_ms", ManagementFactory.getRuntimeMXBean().getUptime(),
            "processors", (long) Runtime.getRuntime().availableProcessors(),
            "wall_anchor_ms", wallAnchorMillis, "monotonic_anchor_nanos", monotonicAnchorNanos));
        values.put("window_duration_nanos", now - previousHealthNanos);
        values.put("gc_count_total", gcCount);
        values.put("gc_millis_total", gcMillis);
        if (healthBaseline) {
            values.put("gc_count_delta", gcCount - previousGcCount);
            values.put("gc_millis_delta", gcMillis - previousGcMillis);
        }
        var os = ManagementFactory.getOperatingSystemMXBean();
        if (os instanceof com.sun.management.OperatingSystemMXBean measured) {
            long cpu = measured.getProcessCpuTime();
            if (cpu >= 0 && previousCpuNanos >= 0) values.put("cpu_time_nanos_delta", cpu - previousCpuNanos);
            previousCpuNanos = cpu;
        }
        previousHealthNanos = now; previousGcCount = gcCount; previousGcMillis = gcMillis;
        healthBaseline = true;
        var delivery = status();
        values.put("admitted", delivery.admitted()); values.put("persisted", delivery.persisted());
        values.put("http_attempted", delivery.attempted()); values.put("http_accepted", delivery.accepted());
        values.put("pending_items", (long) delivery.pendingItems()); values.put("pending_bytes", delivery.pendingBytes());
        values.put("lost", delivery.lost()); values.put("storage_failures", delivery.storageFailures());
        values.put("sdk_discarded", sdkDiscarded.get());
        return TelemetryIncident.info("process.health", Map.of("storage_state", delivery.storageState(), "runtime_state", delivery.state()),
            new TelemetryNumbers(values, Map.of()));
    }
    private void capture(SentryClient client, TelemetryIncident incident) {
        var receipt = receipts.remove(incident.id());
        if (client == null) {
            if (receipt != null) receipt.complete(false);
            rejected.incrementAndGet(); failure = "NO_DESTINATION"; return;
        }
        try {
            if (incident.category().equals("client.operation") || incident.category().equals("server.photography.operation")) {
                var values = incident.context();
                String stage = values.get("stage"), outcome = values.get("outcome");
                if (stage == null || !stage.matches("[A-Z_]{1,80}")) throw new IllegalArgumentException("Invalid operation stage");
                long startedMillis = integer(incident, "started_unix_ms");
                if (startedMillis < 0) throw new IllegalArgumentException("Invalid operation start");
                long started = Math.multiplyExact(startedMillis, 1_000_000L);
                long duration = integer(incident, "duration_nanos");
                if (duration < 0) throw new IllegalArgumentException("Invalid operation duration");
                var options = new TransactionOptions(); options.setBindToScope(false);
                options.setStartTimestamp(new SentryLongDate(started));
                String component = incident.category().startsWith("server.") ? "server" : "client";
                var transaction = scopes.startTransaction(new TransactionContext(component + "." + stage.toLowerCase(Locale.ROOT), component + ".work"), options);
                transaction.setData("veiled.context", values); transaction.setData("process_id", processId);
                incident.numbers().attributes().forEach(transaction::setData);
                if (!launchRunId.isEmpty()) transaction.setData("launch_run_id", launchRunId);
                var status = switch (outcome == null ? "failed" : outcome) {
                    case "completed" -> SpanStatus.OK;
                    case "cancelled", "stale" -> SpanStatus.CANCELLED;
                    case "timed_out" -> SpanStatus.DEADLINE_EXCEEDED;
                    default -> SpanStatus.INTERNAL_ERROR;
                };
                transaction.finish(status, new SentryLongDate(Math.addExact(started, duration)));
                return;
            }
            if (incident.level() == TelemetryIncident.Level.INFO && incident.attachment() == null && incident.failures().isEmpty()) {
                var attributes = new HashMap<String, Object>(incident.context());
                attributes.putAll(incident.numbers().attributes());
                attributes.put("process_id", processId); attributes.put("release", policy.release()); attributes.put("environment", policy.environment());
                if (!launchRunId.isEmpty()) attributes.put("launch_run_id", launchRunId);
                var parameters = io.sentry.logger.SentryLogParameters.create(new SentryLongDate(Math.multiplyExact(incident.unixMillis(), 1_000_000L)),
                    SentryAttributes.fromMap(attributes));
                scopes.logger().log(SentryLogLevel.INFO, parameters, incident.category());
                if (incident.category().equals("client.frame.window")) {
                    var values = incident.context();
                    var metricParameters = io.sentry.metrics.SentryMetricsParameters.create(Map.of("workload", values.getOrDefault("workload", "OTHER")));
                    double count = integer(incident, "active_frames");
                    scopes.metrics().count("veiled.client.frames", count, null, metricParameters);
                    if (count > 0) {
                        scopes.metrics().gauge("veiled.client.frame.window_mean_ms", integer(incident, "window_mean_nanos") / 1_000_000.0, "millisecond", metricParameters);
                        scopes.metrics().gauge("veiled.client.frame.window_max_ms", integer(incident, "window_max_nanos") / 1_000_000.0, "millisecond", metricParameters);
                    }
                }
                return;
            }
            var event = new SentryEvent(new Date(incident.unixMillis()));
            event.setEventId(new SentryId(incident.id())); event.setRelease(policy.release());
            event.setEnvironment(policy.environment()); event.setPlatform("java");
            event.setLevel(switch (incident.level()) { case INFO -> SentryLevel.INFO; case WARNING -> SentryLevel.WARNING; case ERROR -> SentryLevel.ERROR; });
            var message = new Message(); message.setFormatted(incident.category()); event.setMessage(message);
            incident.context().forEach(event::setExtra);
            incident.numbers().attributes().forEach(event::setExtra);
            event.setExtra("process_id", processId);
            if (!launchRunId.isEmpty()) event.setExtra("launch_run_id", launchRunId);
            event.setFingerprints(!incident.grouping().isEmpty() ? incident.grouping()
                : incident.failures().isEmpty() ? List.of(incident.category()) : List.of(incident.category(), "{{ default }}"));
            var exceptions = new ArrayList<SentryException>();
            for (var failure : incident.failures()) {
                var exception = new SentryException(); exception.setType(failure.type());
                var frames = new ArrayList<SentryStackFrame>();
                for (var frame : failure.frames()) {
                    var f = new SentryStackFrame(); f.setModule(frame.className()); f.setFunction(frame.method());
                    f.setFilename(frame.fileName()); f.setLineno(frame.line()); frames.add(f);
                }
                exception.setStacktrace(new SentryStackTrace(frames)); exceptions.add(exception);
            }
            if (!exceptions.isEmpty()) event.setExceptions(exceptions);
            var hint = new Hint();
            if (receipt != null) io.sentry.util.HintUtils.setTypeCheckHint(hint, new PersistenceReceipt(receipt));
            if (incident.attachment() != null) hint.addAttachment(new Attachment(incident.attachment(), "veiled-report.json", "application/json"));
            scopes.captureEvent(event, hint);
        } catch (RuntimeException | LinkageError ignored) { failure = "ENCODING_FAILED"; rejected.incrementAndGet(); }
        finally {
            // The pinned SDK calls this custom transport synchronously. Discarded events have no transport receipt.
            if (receipt != null) receipt.complete(false);
        }
    }
    private static long integer(TelemetryIncident incident, String key) {
        var value = incident.numbers().integers().get(key);
        if (value == null) throw new IllegalArgumentException("Missing numeric measurement: " + key);
        return value;
    }
    @Override public void close() { close(policy.limits().shutdownMillis()); }
    public void close(long timeoutMillis) {
        if (timeoutMillis < 0) throw new IllegalArgumentException("Negative shutdown timeout");
        synchronized (queue) { accepting = false; }
        if (Thread.currentThread() == worker) return;
        try { if (timeoutMillis > 0) worker.join(timeoutMillis); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        if (worker.isAlive()) { state = "DRAIN_INCOMPLETE"; failure = "SHUTDOWN_DEADLINE"; }
    }
}

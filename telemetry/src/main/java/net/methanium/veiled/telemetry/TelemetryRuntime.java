package net.methanium.veiled.telemetry;

import io.sentry.*;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** The collector owns SDK projection; HTTP and profile processing have independent workers. */
public final class TelemetryRuntime implements AutoCloseable {
    private final TelemetryPolicy policy;
    private final Path directory;
    private final InMemoryTelemetryTransport inMemory;
    private final TelemetryMailbox queue;
    private final CompletableFuture<Void> cleanup = new CompletableFuture<>();
    private final java.util.function.LongConsumer closeOwner;
    private volatile ShutdownDeadline deadline;
    public record Submission(boolean admitted, java.util.concurrent.CompletableFuture<Boolean> persisted) {}
    record PersistenceReceipt(java.util.concurrent.CompletableFuture<Boolean> completion) {}
    private final Thread worker;
    private final AtomicLong admitted = new AtomicLong(), rejected = new AtomicLong();
    private final AtomicLong schemaRejected = new AtomicLong();
    private final AtomicLong sdkDiscarded = new AtomicLong();
    private final AtomicLong lostBeforeExport = new AtomicLong();
    private SentryRecordProjector projector;
    private final String processId = UUID.randomUUID().toString();
    private final String launchRunId;
    private final long wallAnchorMillis = System.currentTimeMillis(), monotonicAnchorNanos = System.nanoTime();

    private volatile String state = "COLLECTING", failure = "";
    private volatile DurableTransport transport;
    private volatile Supplier<? extends List<? extends TelemetryRecord>> windowSource = List::of;
    private final java.util.concurrent.ConcurrentHashMap<Long, String> threadRoles = new java.util.concurrent.ConcurrentHashMap<>();
    private long previousHealthNanos = System.nanoTime(), previousCpuNanos = -1, previousGcCount, previousGcMillis;
    private boolean healthBaseline;

    public TelemetryRuntime(TelemetryPolicy policy, Path directory) {
        this(policy, directory, null);
    }
    public TelemetryRuntime(TelemetryPolicy policy, Path directory, InMemoryTelemetryTransport inMemory) {
        this(policy, directory, inMemory, null);
    }
    public TelemetryRuntime(TelemetryPolicy policy, Path directory, InMemoryTelemetryTransport inMemory,
            java.util.function.LongConsumer closeOwner) {
        this.policy = Objects.requireNonNull(policy); this.directory = Objects.requireNonNull(directory);
        this.inMemory = inMemory;
        this.closeOwner = closeOwner;
        ShutdownDeadline.afterMillis(policy.limits().shutdownMillis(), System::nanoTime);
        String suppliedRun = System.getProperty("veiled.telemetry.run_id", "");
        String validRun = "";
        try {
            if (suppliedRun.length() == 36 && UUID.fromString(suppliedRun).toString().equalsIgnoreCase(suppliedRun))
                validRun = suppliedRun.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ignored) { }
        launchRunId = validRun;
        queue = new TelemetryMailbox(policy.limits().queueItems());
        worker = new Thread(this::run, "veiled-telemetry"); worker.setDaemon(true); worker.start();
    }
    public boolean submit(TelemetryRecord record) { return admit(new TelemetryMailbox.Entry(Objects.requireNonNull(record), null)); }

    public void reportFailure(String category, CaptureOrigin origin, Map<String, String> context, Throwable problem, TraceLink trace) {
        if (problem instanceof VirtualMachineError || problem instanceof ThreadDeath || SanitizedFailure.expected(problem)) return;
        try {
            var sanitized = SanitizedFailure.capture(problem);
            submit(new TelemetryIncident(UUID.randomUUID(), System.currentTimeMillis(), category, TelemetryIncident.Level.ERROR,
                IncidentKind.ERROR, origin, context, TelemetryNumbers.EMPTY, List.of(category, "{{ default }}"),
                sanitized.incidentFailures(), trace, null));
        } catch (RuntimeException | LinkageError rejected) {
            schemaRejected();
        }
    }

    public void schemaRejected() { schemaRejected.incrementAndGet(); }

    private boolean admit(TelemetryMailbox.Entry entry) {
        var admission = queue.offer(entry);
        if (admission.displaced() != null) {
            lostBeforeExport.incrementAndGet();
            admission.displaced().complete(false);
        }
        if (admission.accepted()) admitted.incrementAndGet();
        else {
            rejected.incrementAndGet();
            entry.complete(false);
        }
        return admission.accepted();
    }

    /** A true receipt requires both local persistence barriers. */
    public Submission submitPersisted(TelemetryIncident incident) {
        var receipt = new CompletableFuture<Boolean>();
        return new Submission(admit(new TelemetryMailbox.Entry(Objects.requireNonNull(incident), new PersistenceReceipt(receipt))), receipt);
    }
    public void windowSource(Supplier<? extends List<? extends TelemetryRecord>> source) { windowSource = Objects.requireNonNull(source); }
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
        SentryOptions options = null;
        RollingProfile profile = null;
        var profiler = java.util.concurrent.Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("veiled-telemetry-profile").factory());
        var collector = new Collector();
        try {
            {
                options = new SentryOptions();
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
                var scopes = new Scopes(new Scope(options), new Scope(options), new Scope(options), "veiled.private-playtest");
                scopes.bindClient(client);
                projector = new SentryRecordProjector(scopes, policy, processId, launchRunId);
            }
            if (policy.dsn().isEmpty() && inMemory == null) state = "LOCAL_ONLY";
            // Test captures are deterministic and cannot start a recording or touch the filesystem.
            if (inMemory == null) {
                try { profile = new RollingProfile(directory, policy.limits()); }
                catch (Exception | LinkageError unavailable) { failure = "PROFILE_UNAVAILABLE"; }
            }
            var captureClient = client;
            var recording = profile;
            collector.next = System.nanoTime();
            while (queue.accepting() || !queue.empty()) {
                collectorTurn(queue, entry -> capture(captureClient, entry, collector.profileEvidence),
                    () -> collector.collect(recording, profiler),
                    () -> { if (transport != null) transport.retryOne(); },
                    () -> collector.periodic.hasNext() ? 0 : 250);
            }
        } catch (Exception | LinkageError problem) {
            state = "CONFIGURATION_FAILED"; failure = "INITIALIZATION_OR_WORKER_FAILED";
        } finally {
            var discarded = queue.discard();
            lostBeforeExport.addAndGet(discarded.size());
            discarded.forEach(entry -> entry.complete(false));
            while (collector.periodic.hasNext()) {
                collector.periodic.next();
                lostBeforeExport.incrementAndGet();
            }
            if (collector.summary != null) collector.summary.cancel(true);
            if (profile != null) profiler.submit(profile::close);
            profiler.shutdown();

            ShutdownDeadline closing;
            synchronized (queue) {
                if (deadline == null) deadline = ShutdownDeadline.afterMillis(policy.limits().shutdownMillis(), System::nanoTime);
                closing = deadline;
            }
            if (transport != null) transport.prepareClose(closing);
            try {
                if (client != null) {
                    options.setShutdownTimeoutMillis(TimeUnit.NANOSECONDS.toMillis(closing.remainingNanos()));
                    client.close(false);
                }
            } catch (RuntimeException | LinkageError ignored) { failure = "EXPORTER_CLOSE_FAILED"; }
            boolean interrupted = Thread.interrupted();
            while (!profiler.isTerminated()) {
                try { profiler.awaitTermination(1, TimeUnit.SECONDS); }
                catch (InterruptedException ignored) { interrupted = true; }
            }
            if (!state.equals("CONFIGURATION_FAILED")) {
                state = transport != null && transport.status(0, 0, "", "").pendingItems() > 0 ? "CLOSED_WITH_PENDING" : "CLOSED";
            }
            cleanup.complete(null);
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
    @FunctionalInterface
    interface CollectorWork {
        void run() throws InterruptedException;
    }

    static void collectorTurn(TelemetryMailbox queue, Consumer<TelemetryMailbox.Entry> capture,
            CollectorWork collect, Runnable retry, LongSupplier waitMillis) throws InterruptedException {
        var urgent = queue.pollHighPriority();
        if (urgent != null) capture.accept(urgent);

        if (queue.accepting()) collect.run();

        var routine = queue.pollRoutine();
        if (routine != null) capture.accept(routine);

        if (queue.accepting()) retry.run();

        if (urgent == null && routine == null) {
            var entry = queue.poll(queue.accepting() ? waitMillis.getAsLong() : 0);
            if (entry != null) capture.accept(entry);
        }
    }

    private final class Collector {
        private java.util.concurrent.Future<RollingProfile.Summary> summary;
        private Iterator<? extends TelemetryRecord> periodic = List.<TelemetryRecord>of().iterator();
        private RollingProfile.Summary profileEvidence;
        private long next;

        private void collect(RollingProfile recording, java.util.concurrent.ExecutorService profiler)
                throws InterruptedException {
            if (summary != null && summary.isDone()) {
                try {
                    profileEvidence = summary.get();
                    if (!admit(new TelemetryMailbox.Entry(profileEvidence.observation(), null))) {
                        lostBeforeExport.incrementAndGet();
                    }
                } catch (java.util.concurrent.ExecutionException failed) {
                    failure = "PROFILE_SUMMARY_FAILED";
                }
                summary = null;
            }

            long now = System.nanoTime();
            if (now - next >= 0 && !periodic.hasNext()) {
                try {
                    var batch = new ArrayList<TelemetryRecord>(windowSource.get());
                    batch.addFirst(health());
                    periodic = batch.iterator();
                } catch (RuntimeException | LinkageError ignored) {
                    failure = "WINDOW_EXPORT_FAILED";
                }
                if (recording != null && summary == null) {
                    var roles = Map.copyOf(threadRoles);
                    summary = profiler.submit(() -> recording.summary(roles));
                }
                next = now + TimeUnit.MILLISECONDS.toNanos(policy.limits().intervalMillis());
            }
            if (periodic.hasNext() && !admit(new TelemetryMailbox.Entry(periodic.next(), null))) {
                lostBeforeExport.incrementAndGet();
            }
        }
    }

    private TelemetryObservation health() {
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
        values.put("schema_rejected", schemaRejected.get());
        return TelemetryObservation.info("process.health", Map.of("storage_state", delivery.storageState(), "runtime_state", delivery.state()),
            new TelemetryNumbers(values, Map.of()));
    }
    private void capture(SentryClient client, TelemetryMailbox.Entry entry, RollingProfile.Summary profileEvidence) {
        var record = entry.record();
        if (client == null) {
            entry.complete(false);
            rejected.incrementAndGet(); failure = "NO_DESTINATION"; return;
        }
        try {
            projector.capture(record, entry.receipt(), profileEvidence);
        } catch (RuntimeException | LinkageError ignored) { failure = "ENCODING_FAILED"; rejected.incrementAndGet(); }
        finally {
            // The pinned SDK calls this custom transport synchronously. Discarded events have no transport receipt.
            entry.complete(false);
        }
    }
    @Override public void close() { close(policy.limits().shutdownMillis()); }

    public void close(long timeoutMillis) {
        var requested = ShutdownDeadline.afterMillis(timeoutMillis, System::nanoTime);
        if (closeOwner != null) {
            closeOwner.accept(timeoutMillis);
            return;
        }
        closeFromOwner(requested);
        awaitCleanup(requested.remainingNanos() < deadline.remainingNanos() ? requested : deadline);
    }

    public CompletableFuture<Void> closeFromOwner(ShutdownDeadline inherited) {
        synchronized (queue) {
            if (deadline == null) deadline = Objects.requireNonNull(inherited);
            queue.seal();
        }
        return cleanup.copy();
    }

    void ownerQuiescenceIncomplete() { failure = "OWNER_QUIESCENCE_INCOMPLETE"; }
    void noteDrainIncomplete() {
        if (!cleanup.isDone()) { state = "DRAIN_INCOMPLETE"; failure = "SHUTDOWN_DEADLINE"; }
    }

    private void awaitCleanup(ShutdownDeadline closing) {
        if (Thread.currentThread() == worker) return;
        try {
            long remaining = closing.remainingNanos();
            if (remaining > 0) cleanup.get(remaining, TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ignored) { }
        if (!cleanup.isDone()) { state = "DRAIN_INCOMPLETE"; failure = "SHUTDOWN_DEADLINE"; }
    }
}

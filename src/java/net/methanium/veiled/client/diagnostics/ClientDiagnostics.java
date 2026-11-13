package net.methanium.veiled.client.diagnostics;

import com.mojang.blaze3d.systems.RenderSystem;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientMapEditorState;
import net.methanium.veiled.debug.client.*;
import net.minecraft.client.Minecraft;
import net.methanium.veiled.telemetry.TelemetryHub;

/**
 * Client adapter only. No domain state objects, player identifiers, content, or
 * server addresses cross the DiagnosticReport boundary.
 */
public final class ClientDiagnostics {
    // Initial diagnostic policy, not measured performance claims.
    private static final int FRAME_CAPACITY = 2048;
    private static final int SPAN_CAPACITY = 2048;
    private static final long SLOW_FRAME_NANOS = 50_000_000L;
    private static final int RETAINED_REPORTS = 16;
    private static final int MAX_PENDING_WORK = 4;
    private static volatile ClientDiagnostics instance;
    private static final Map<String, Set<String>> UI_OPEN_ATTRIBUTES = Map.of(
        "requested_surface", Set.of("book", "inventory", "shop", "setup"),
        "content_source", Set.of("cached", "pending"),
        "background_source", Set.of("fallback", "custom", "paper", "unknown"),
        "end_reason", Set.of("ready", "user_cancelled", "superseded", "scope_changed", "rejected", "timed_out", "failed"));
    private static final Set<String> UI_OPEN_METRICS = Set.of("input_to_request_nanos", "input_to_response_nanos",
        "input_to_screen_nanos", "input_to_background_nanos", "input_to_content_nanos", "input_to_menu_nanos",
        "request_to_response_nanos", "background_to_content_nanos");

    private record Observation(ClientFlightRecorder recorder, UiHistory history) {
        Observation(ClientFlightRecorder recorder) {
            this(recorder, new UiHistory());
        }
    }

    private final Path reportDirectory;
    private final DiagnosticReportStore store;
    private final UUID session = UUID.randomUUID();
    private final AtomicLong dropped = new AtomicLong();
    private final DiagnosticWorkQueue worker = new DiagnosticWorkQueue(MAX_PENDING_WORK, dropped::incrementAndGet);
    private final Object lifecycleLock = new Object();
    private final LocalDiagnosticProfile profile = new LocalDiagnosticProfile();
    private final IncidentAdmission admission = new IncidentAdmission();
    private final StageWindowAccumulator stageWindows = new StageWindowAccumulator();
    private final ClientWatchdog watchdog = new ClientWatchdog();
    private static final DiagnosticWorkload[] WORKLOADS = DiagnosticWorkload.values();
    private final FrameWindowAccumulator[] frameWindows = Arrays.stream(WORKLOADS)
        .map(ignored -> new FrameWindowAccumulator(new long[] {
            8_333_334L, 16_666_667L, 25_000_000L, 33_333_334L, 50_000_000L, 100_000_000L, 250_000_000L, 1_000_000_000L
        })).toArray(FrameWindowAccumulator[]::new);
    private final SustainedFrameDetector[] sustainedFrames = Arrays.stream(WORKLOADS)
        .map(ignored -> new SustainedFrameDetector(120, 2_000_000_000L, 0.25, 0.10, 2))
        .toArray(SustainedFrameDetector[]::new);
    private long lastFrameBoundary, frameWindowStarted, frameWindowUnixMillis, frameWindowSequence;
    private boolean hasFrameBoundary;
    private FrameWindowAccumulator.Coverage previousCoverage;
    private Object previousScreenObject;
    private long previousBudgetNanos;
    private final Properties build = new Properties();
    private final String release;
    private volatile Observation observation;
    private volatile Map<String, String> environment = Map.of();
    private volatile String phase = "NO_MATCH";
    private volatile String screen = "menu";
    private volatile boolean sprinting, moving, focused, closed;
    private volatile long framesObserved, eligibleFramesObserved;
    private Object previousLevel;
    private boolean previousEligible;
    private DiagnosticWorkload previousWorkload = DiagnosticWorkload.INELIGIBLE;
    private long previousSceneRevision, previousConnectionGeneration;
    private Observation previousObservation;
    private boolean previousSprinting, previousMoving;
    private String previousPhase = "NO_MATCH", previousScreen = "menu";
    private long tickStarted, lastEnvironmentRefresh;
    private long configurationRevision;
    private boolean crashReported;
    private CompletableFuture<String> drain;

    private ClientDiagnostics() {
        var loader = FabricLoader.getInstance();
        reportDirectory = loader.getGameDir().resolve("debug/veiled/client-diagnostics");
        store = new DiagnosticReportStore(reportDirectory, RETAINED_REPORTS);
        // Preserve the legacy settings file, but never use it as collection policy or destination.
        observation = new Observation(newRecorder());
        try (var input = ClientDiagnostics.class.getResourceAsStream("/veiled-diagnostics-build.properties")) {
            if (input != null) build.load(input);
        } catch (java.io.IOException ignored) {
            // Missing build identity is reported as development, never guessed.
        }
        String buildId = build.getProperty("build", "development");
        release = TelemetryHub.policy().release();
        environment = Map.of("release", release, "build", buildId);
        lastEnvironmentRefresh = System.nanoTime();
        frameWindowStarted = lastEnvironmentRefresh;
        frameWindowUnixMillis = System.currentTimeMillis();
    }

    public static void initialize() {
        if (instance != null) return;
        instance = new ClientDiagnostics();
        TelemetryHub.evidenceDrain(ClientDiagnostics::stopEvidenceQueue);
        TelemetryHub.clientHealth(() -> {
            var current = instance;
            return net.methanium.veiled.telemetry.TelemetryIncident.info("client.collection.health", Map.of(),
                new net.methanium.veiled.telemetry.TelemetryNumbers(Map.of(
                    "frames_observed", current.framesObserved, "eligible_frames_observed", current.eligibleFramesObserved,
                    "failed_or_dropped_work", current.dropped.get(), "incident_occurrences", current.admission.occurrences(),
                    "suppressed_captures", current.admission.suppressed()), Map.of()));
        });
        ClientDiagnosticsCommands.register();
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            var current = instance;
            if (current != null) current.tickStarted = System.nanoTime();
        });
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> instance.refreshEnvironment(client));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if(!net.methanium.veiled.client.ClientRoomSession.currentConnection(handler.getConnection()))return;
            var current = instance;
            if (current != null) {
                current.observation.recorder().suspend();
                current.previousEligible = false;
                current.previousLevel = null;
                current.phase = "NO_MATCH";
                current.screen = "menu";
                current.sprinting = current.moving = false;
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> shutdown());
    }

    /** Register after Veiled's other END_CLIENT_TICK listeners. */
    public static void registerTickEnd() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var current = instance;
            if (current == null || !current.collecting()) return;
            finish(DiagnosticStage.CLIENT_TICK, current.tickStarted, 1);
            long now = System.nanoTime();
            if (now - current.lastEnvironmentRefresh >= 1_000_000_000L || current.environment.isEmpty()) {
                current.refreshEnvironment(client);
            }
        });
    }

    public static long start() { return System.nanoTime(); }

    public static final class WorkToken {
        private final Observation observation;
        private final long startedNanos;
        private final long startedUnixMillis;
        private final AtomicBoolean finished = new AtomicBoolean();
        private final AtomicBoolean errorRecorded = new AtomicBoolean();
        private final UUID operationId;
        private final UUID parentOperationId;
        private final net.methanium.veiled.client.ClientRoomSession.Token connection;
        private final Map<String, String> context;
        private WorkToken(Observation observation, net.methanium.veiled.client.ClientRoomSession.Token connection,
                          Map<String, String> context, UUID operationId, UUID parentOperationId) {
            this(observation, connection, context, operationId, parentOperationId, UiOpenTimings.captureStart());
        }
        private WorkToken(Observation observation, net.methanium.veiled.client.ClientRoomSession.Token connection,
                          Map<String, String> context, UUID operationId, UUID parentOperationId, UiOpenTimings.Start start) {
            this.observation = observation;
            startedNanos = start.monotonicNanos();
            startedUnixMillis = start.unixMillis();
            this.connection = connection;
            this.context = Map.copyOf(context);
            this.operationId = operationId;
            this.parentOperationId = parentOperationId;
        }

        private Map<String, String> context() {
            var values = new HashMap<>(context);
            values.put("operation_id", operationId.toString());
            if (parentOperationId != null) values.put("parent_operation_id", parentOperationId.toString());
            values.put("connection_generation", Long.toString(connection.generation()));
            values.put("work_origin", connection.equals(net.methanium.veiled.client.ClientRoomSession.token())
                ? "current" : "stale_connection");
            return Map.copyOf(values);
        }
    }

    public static WorkToken beginWork() {
        return beginOperation(UUID.randomUUID());
    }
    public static WorkToken beginOperation(UUID operationId) {
        return beginOperation(operationId, UiOpenTimings.captureStart());
    }
    public static WorkToken beginOperation(UUID operationId, UiOpenTimings.Start start) {
        var current = instance;
        if (current == null) return null;
        var observed = current.observation;
        try {
            return current.collecting() ? new WorkToken(observed,
                net.methanium.veiled.client.ClientRoomSession.token(), current.currentContext(), Objects.requireNonNull(operationId), null, start) : null;
        } catch (RuntimeException | LinkageError ignored) {
            current.dropped.incrementAndGet();
            return null;
        }
    }
    public static WorkToken beginWork(WorkToken permission) {
        var current=instance;
        if(current==null || permission==null || !current.collecting())return null;
        return new WorkToken(permission.observation,permission.connection,permission.context,UUID.randomUUID(),permission.operationId);
    }

    public static void completeWork(DiagnosticStage stage, WorkToken work, long units, WorkOutcome outcome,
            DiagnosticFailurePoint point, Throwable failure) {
        completeWork(stage, work, units, outcome, point, failure, Map.of(), Map.of());
    }
    public static void completeWork(DiagnosticStage stage, WorkToken work, long units, WorkOutcome outcome,
            DiagnosticFailurePoint point, Throwable failure, Map<String, String> attributes, Map<String, Long> measurements) {
        if (units < 0 || outcome == null || outcome.recordsFailure() && point == null)
            throw new IllegalArgumentException("Invalid work completion");
        var current = instance;
        if (current == null || work == null || stage == null || !work.finished.compareAndSet(false, true)) return;
        try {
            if (failure != null && outcome.recordsFailure()) error(point, WorkOutcome.unwrap(failure), work);
            long duration = System.nanoTime() - work.startedNanos;
            work.observation.recorder().span(stage, work.startedNanos, duration, units);
            current.stageWindows.record(stage, duration, units);
            var values = new HashMap<>(work.context());
            attributes.forEach((key, value) -> {
                if (!UI_OPEN_ATTRIBUTES.getOrDefault(key, Set.of()).contains(value)) throw new IllegalArgumentException("Unknown UI diagnostic attribute");
                values.put(key, value);
            });
            values.put("stage", stage.name());
            values.put("outcome", outcome.wireValue());
            var longs = new HashMap<String, Long>();
            measurements.forEach((key, value) -> {
                if (!UI_OPEN_METRICS.contains(key) || value == null || value < 0) throw new IllegalArgumentException("Invalid UI diagnostic duration");
                longs.put(key, value);
            });
            longs.put("duration_nanos", duration); longs.put("started_unix_ms", work.startedUnixMillis); longs.put("units", units);
            var numbers = new net.methanium.veiled.telemetry.TelemetryNumbers(longs, Map.of());
            if (!TelemetryHub.submit(net.methanium.veiled.telemetry.TelemetryIncident.info("client.operation", values, numbers)))
                current.dropped.incrementAndGet();
        }
        catch (RuntimeException | LinkageError ignored) { current.dropped.incrementAndGet(); }
    }

    public static void navigation(UiMark mark) {
        var current = instance;
        if (current == null) return;
        var observed = current.observation;
        if (current.collecting()) observed.history().add(mark);
    }

    public static void signal(DiagnosticSignal signal) { signal(signal, beginWork()); }

    public static void signal(DiagnosticSignal signal, WorkToken work) {
        var current = instance;
        if (current == null || work == null || signal == null || !current.collecting()) return;
        long now = System.nanoTime();
        try {
            if (!current.admission.acquire(0x100000000L + signal.ordinal(), now)) return;
            current.enqueue(new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(), now,
                DiagnosticReport.Kind.ANOMALY, null, null, 0, 0, work.context(),
                work.observation.recorder().snapshot(), signal, work.observation.history().snapshot()), false, work.observation);
        } catch (RuntimeException | LinkageError ignored) { current.dropped.incrementAndGet(); }
    }

    public static void finish(DiagnosticStage stage, long startedNanos, long actualWorkUnits) {
        var current = instance;
        if (current == null) return;
        Observation observed = current.observation;
        if (!current.collecting()) return;
        try {
            long duration = System.nanoTime() - startedNanos;
            observed.recorder().span(stage, startedNanos, duration, actualWorkUnits);
            current.stageWindows.record(stage, duration, actualWorkUnits);
        } catch (RuntimeException | LinkageError ignored) { current.dropped.incrementAndGet(); }
    }

    /** Entry-to-entry application intervals include frame pacing; this is not a GPU timer. */
    public static void frameBoundary(Minecraft client) {
        var current = instance;
        if (current == null) return;
        Observation observed = current.observation;
        if (!current.collecting()) return;
        long now = System.nanoTime();
        if (!current.hasFrameBoundary) TelemetryHub.registerThread(Thread.currentThread(), "render");
        var coverage = ClientFrameClassifier.scene(client.getWindow().isIconified(), client.getWindow().isFocused(),
            client.gui.overlay() != null || client.level == null && client.gui.screen() == null,
            client.isPaused(), client.gui.screen() != null);
        int cap = client.options.framerateLimit().get();
        long budgetNanos = ClientFrameClassifier.targetPeriodNanos(
            cap >= net.minecraft.client.Options.UNLIMITED_FRAMERATE_CUTOFF ? 0 : cap, client.options.enableVsync().get());
        boolean eligible = coverage == FrameWindowAccumulator.Coverage.ACTIVE_WORLD || coverage == FrameWindowAccumulator.Coverage.ACTIVE_UI;
        current.watchdog.heartbeat(now, eligible);
        var workload = RoomDiagnosticScene.classify(client.gui.screen());
        long revision = RoomDiagnosticScene.revision();
        long connectionGeneration = net.methanium.veiled.client.ClientRoomSession.token().generation();
        boolean sameWindow = current.previousLevel == client.level && current.previousObservation == observed
            && current.previousWorkload == workload && current.previousSceneRevision == revision
            && current.previousConnectionGeneration == connectionGeneration
            && current.previousCoverage == coverage && current.previousScreenObject == client.gui.screen()
            && current.previousBudgetNanos == budgetNanos;
        if (current.hasFrameBoundary) {
            current.frameWindows[current.previousWorkload.ordinal()].add(now - current.lastFrameBoundary,
                ClientFrameClassifier.interval(current.previousCoverage, coverage, sameWindow), current.previousBudgetNanos, 1_000_000L);
            if (current.previousBudgetNanos != budgetNanos) current.flushFrameWindows(now);
        }
        current.lastFrameBoundary = now;
        current.hasFrameBoundary = true;
        if (now - current.frameWindowStarted >= TimeUnit.MILLISECONDS.toNanos(TelemetryHub.policy().limits().intervalMillis()))
            current.flushFrameWindows(now);
        if (!sameWindow) {
            observed.recorder().suspend();
            current.previousEligible = false;
            current.previousLevel = client.level;
        }
        current.framesObserved++;
        if (eligible && current.previousEligible) current.eligibleFramesObserved++;
        var stall = observed.recorder().frame(now, eligible && current.previousEligible && sameWindow, workload);
        if (stall.isPresent() && current.admission.acquire(0x200000000L + workload.ordinal(), now)) {
            var incident = stall.get();
            var context = current.context(current.previousPhase, current.previousScreen,
                current.previousSprinting, current.previousMoving, true);
            current.enqueue(new DiagnosticReport(UUID.randomUUID(), current.session,
                System.currentTimeMillis(), now, DiagnosticReport.Kind.FRAME_STALL, null, null,
                incident.intervalNanos(), incident.baselineNanos(), context, observed.recorder().snapshot(), null, observed.history().snapshot()), false, observed);
        }
        current.focused = client.getWindow().isFocused();
        current.sprinting = client.player != null && client.player.isSprinting();
        current.moving = client.player != null && client.player.getDeltaMovement().lengthSqr() > 0.000001;
        var view = ClientGameState.view();
        current.phase = view == null ? "NO_MATCH" : view.phase().name();
        current.screen = client.gui.screen() != null ? "menu"
            : ClientMapEditorState.view() != null ? "editor" : eligible ? "world" : "loading";
        current.previousEligible = eligible;
        current.previousSprinting = current.sprinting;
        current.previousMoving = current.moving;
        current.previousPhase = current.phase;
        current.previousScreen = current.screen;
        current.previousWorkload = workload;
        current.previousSceneRevision = revision;
        current.previousConnectionGeneration = connectionGeneration;
        current.previousObservation = observed;
        current.previousCoverage = coverage;
        current.previousScreenObject = client.gui.screen();
        current.previousBudgetNanos = budgetNanos;
    }

    private void flushFrameWindows(long now) {
        long started = frameWindowStarted;
        long unixMillis = frameWindowUnixMillis;
        long sequence = ++frameWindowSequence;
        frameWindowStarted = now;
        frameWindowUnixMillis = System.currentTimeMillis();
        var stages = stageWindows.drain();
        var batch = new ArrayList<net.methanium.veiled.telemetry.TelemetryIncident>();
        for (var stage : stages) {
            var numbers = new HashMap<String, Long>(Map.of("count", stage.count(), "sum_nanos", stage.sumNanos(),
                "maximum_nanos", stage.maximumNanos(), "units", stage.units(), "sequence", sequence,
                "window_duration_nanos", now - started, "configuration_revision", configurationRevision));
            for (int i = 0; i < stage.histogram().size(); i++) numbers.put("duration_bucket_" + i, stage.histogram().get(i));
            batch.add(net.methanium.veiled.telemetry.TelemetryIncident.info("client.stage.window",
                Map.of("stage", stage.stage().name(), "histogram_schema", "log2_ns_v1"),
                new net.methanium.veiled.telemetry.TelemetryNumbers(numbers, Map.of())));
        }
        for (var workload : WORKLOADS) {
            var window = frameWindows[workload.ordinal()].drain();
            if (Arrays.stream(window.countByCoverage()).sum() == 0 && window.invalidIntervals() == 0) continue;
            var sustained = sustainedFrames[workload.ordinal()].update(window);
            if (sustained == SustainedFrameDetector.State.DEGRADED && admission.acquire(0x300000000L + workload.ordinal(), now)) {
                var observed = observation;
                enqueue(new DiagnosticReport(UUID.randomUUID(), session, System.currentTimeMillis(), now,
                    DiagnosticReport.Kind.FRAME_STALL, null, null, window.maximumActiveNanos(), previousBudgetNanos,
                    Map.of("workload", workload.name(), "release", release), observed.recorder().snapshot(), null,
                    observed.history().snapshot()), false, observed);
            }
            {
                var values = new HashMap<String, String>();
                values.put("component", "client");
                values.put("workload", workload.name());
                values.put("policy_version", "1");
                values.put("sustained_state", sustained.name());
                values.put("sequence", Long.toString(sequence));
                values.put("window_start_unix_ms", Long.toString(unixMillis));
                values.put("window_duration_nanos", Long.toString(now - started));
                values.put("coverage_names", Arrays.toString(FrameWindowAccumulator.Coverage.values()));
                values.put("coverage_counts", Arrays.toString(window.countByCoverage()));
                values.put("coverage_nanos", Arrays.toString(window.nanosByCoverage()));
                values.put("duration_upper_bounds_nanos", Arrays.toString(window.durationUpperBoundsNanos()));
                values.put("active_duration_buckets", Arrays.toString(window.activeDurationBuckets()));
                values.put("active_frames", Long.toString(window.activeFrames()));
                values.put("active_nanos", Long.toString(window.activeNanos()));
                values.put("window_max_nanos", Long.toString(window.maximumActiveNanos()));
                values.put("window_mean_nanos", window.activeFrames() == 0 ? "0" : Long.toString(window.activeNanos() / window.activeFrames()));
                values.put("budgeted_frames", Long.toString(window.budgetedFrames()));
                values.put("budgeted_nanos", Long.toString(window.budgetedNanos()));
                values.put("over_budget_frames", Long.toString(window.overBudgetFrames()));
                values.put("excess_budget_nanos", Long.toString(window.excessBudgetNanos()));
                values.put("invalid_intervals", Long.toString(window.invalidIntervals()));
                var numbers = new HashMap<String, Long>();
                for (var key : List.of("sequence", "window_start_unix_ms", "window_duration_nanos", "active_frames", "active_nanos",
                        "window_max_nanos", "window_mean_nanos", "budgeted_frames", "budgeted_nanos", "over_budget_frames",
                        "excess_budget_nanos", "invalid_intervals")) numbers.put(key, Long.parseLong(values.remove(key)));
                values.remove("coverage_counts"); values.remove("coverage_nanos"); values.remove("active_duration_buckets");
                numbers.put("configuration_revision", configurationRevision);
                for (int i = 0; i < window.countByCoverage().length; i++) {
                    numbers.put("coverage_count_" + i, window.countByCoverage()[i]);
                    numbers.put("coverage_nanos_" + i, window.nanosByCoverage()[i]);
                }
                for (int i = 0; i < window.activeDurationBuckets().length; i++)
                    numbers.put("active_duration_bucket_" + i, window.activeDurationBuckets()[i]);
                values.put("frame_budget_source", environment.getOrDefault("frame_budget_source", "unknown"));
                batch.add(net.methanium.veiled.telemetry.TelemetryIncident.info("client.frame.window", values,
                    new net.methanium.veiled.telemetry.TelemetryNumbers(numbers, Map.of())));
            }
        }
        if (!batch.isEmpty()) worker.submit(() -> {
            for (var incident : batch) if (!TelemetryHub.submit(incident)) dropped.incrementAndGet();
            return "Measurement batch processed.";
        }).thenAccept(result -> {
            if (DiagnosticWorkQueue.REJECTED.equals(result) || DiagnosticWorkQueue.DISCARDED.equals(result)
                    || DiagnosticWorkQueue.FAILED.equals(result)) dropped.addAndGet(batch.size());
        });
    }

    /** Capture unexpected faults at their recovery boundary, keeping existing game behavior. */
    public static void error(DiagnosticFailurePoint point, Throwable failure) {
        error(point,failure,beginWork());
    }

    public static void error(DiagnosticFailurePoint point, Throwable failure, WorkToken work) {
        var current = instance;
        if (current == null || point == null || failure == null
                || work==null
                || failure instanceof VirtualMachineError || failure instanceof ThreadDeath) return;
        Observation observed = work.observation;
        if (!current.collecting()) return;
        try {
            if (SanitizedFailure.expected(failure) || !work.errorRecorded.compareAndSet(false, true)) return;
            long now = System.nanoTime();
            if (!current.admitError(point, failure, now)) return;
            var report = new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(),
                now, DiagnosticReport.Kind.ERROR, point, SanitizedFailure.capture(failure), 0, 0,
                work.context(), observed.recorder().snapshot(), null, observed.history().snapshot());
            var pending = current.enqueue(report, point == DiagnosticFailurePoint.CLIENT_CRASH, observed);
            if (point == DiagnosticFailurePoint.CLIENT_CRASH) {
                // Fatal path only. Do not delay normal frames or recoverable error handling.
                try { pending.get(1, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                catch (ExecutionException | TimeoutException ignored) { }
            }
        } catch (RuntimeException | LinkageError ignored) {
            current.dropped.incrementAndGet();
        }
    }

    private synchronized boolean admitError(DiagnosticFailurePoint point, Throwable failure, long now) {
        if (point == DiagnosticFailurePoint.CLIENT_CRASH) {
            if (crashReported) { dropped.incrementAndGet(); return false; }
            crashReported = true;
            return true;
        }
        return admission.acquire(IncidentAdmission.fingerprint(point, failure), now);
    }

    private CompletableFuture<String> enqueue(DiagnosticReport report, boolean crash, Observation observed) {
        return enqueue(report, crash, observed, report.kind() != DiagnosticReport.Kind.MANUAL);
    }

    private CompletableFuture<String> enqueue(DiagnosticReport report, boolean crash, Observation observed, boolean remote) {
        Callable<String> operation = () -> {
            byte[] bytes = DiagnosticJson.encode(report).getBytes(StandardCharsets.UTF_8);
            String local;
            try {
                local = "Diagnostic report saved locally: " + store.write(report, bytes);
            } catch (java.io.IOException | RuntimeException failure) {
                dropped.incrementAndGet();
                local = "Local report could not be saved.";
            }
            boolean queued = false;
            if (remote && !TelemetryHub.policy().dsn().isEmpty()) {
                var incident = SentryDiagnosticTransport.project(report, bytes);
                if (crash) {
                    var submission = TelemetryHub.submitPersisted(incident);
                    try {
                        boolean persisted = submission.persisted().get(1, TimeUnit.SECONDS);
                        return local + (persisted ? " Telemetry envelope persisted; delivery is unconfirmed."
                            : submission.admitted() ? " Telemetry admitted; persistence is unconfirmed." : " Telemetry admission rejected.");
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    } catch (ExecutionException | TimeoutException ignored) { }
                    return local + " Telemetry persistence is unconfirmed.";
                }
                queued = TelemetryHub.submit(incident);
            }
            return local + (queued ? " Submitted to telemetry; this is not delivery confirmation." : " No upload submitted.");
        };
        // Reserve queue space for the final crash independently of recoverable reports.
        if (crash) {
            synchronized (lifecycleLock) {
                if (!collecting()) return CompletableFuture.completedFuture("Diagnostics are stopping.");
                return worker.terminal(operation);
            }
        }
        if (!collecting()) return CompletableFuture.completedFuture("Diagnostics are stopping.");
        return worker.submit(operation);
    }

    public static CompletableFuture<String> exportLocal() {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        Observation observed = current.observation;
        if (!current.collecting()) return CompletableFuture.completedFuture("Diagnostics are stopping.");
        var report = new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(),
            System.nanoTime(), DiagnosticReport.Kind.MANUAL, null, null, 0, 0,
            current.currentContext(), observed.recorder().snapshot(), null, observed.history().snapshot());
        return current.enqueue(report, false, observed);
    }

    /** Explicit destination check. No fake exception or gameplay history is created. */
    public static CompletableFuture<String> testUpload() {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        Observation observed = current.observation;
        if (!current.collecting() || TelemetryHub.policy().dsn().isEmpty())
            return CompletableFuture.completedFuture("This build has no telemetry destination.");
        var report = new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(),
            System.nanoTime(), DiagnosticReport.Kind.TEST_UPLOAD, null, null, 0, 0,
            current.environment, new ClientFlightRecorder.Snapshot(List.of(), List.of()));
        return current.enqueue(report, false, observed);
    }

    /** A report action is distinct from a local export and never enables collection. */
    public static CompletableFuture<String> reportIssue() {
        var current = instance;
        if (current == null || !current.collecting())
            return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        var observed = current.observation;
        var report = new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(),
            System.nanoTime(), DiagnosticReport.Kind.MANUAL, null, null, 0, 0,
            current.currentContext(), observed.recorder().snapshot(), null, observed.history().snapshot());
        return current.enqueue(report, false, observed, true);
    }

    public static String status() {
        var current = instance;
        if (current == null) return "Diagnostics are unavailable.";
        var policy = TelemetryHub.policy();
        String destination = policy.dsn().isEmpty() ? "not configured" : java.net.URI.create(policy.dsn()).getHost();
        return "Diagnostics: " + (policy.privatePlaytest() ? "private-playtest, always enabled" : "development")
            + "; remote destination: " + destination + "; failed/dropped operations and suppressed errors: " + current.dropped.get()
            + "; incident occurrences: " + current.admission.occurrences() + "; suppressed captures: " + current.admission.suppressed()
            + "; delivery: " + TelemetryHub.status()
            + ". Local exports never upload. Technical reports exclude game content and raw logs.";
    }

    public static CompletableFuture<String> clearLocal() {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        synchronized (current.lifecycleLock) {
            if (current.closed) return CompletableFuture.completedFuture("Diagnostics are stopping.");
            current.observation = new Observation(newRecorder());
            current.previousEligible = false;
            return current.worker.submit(() -> {
                current.store.clear();
                return "Retained JSON reports and timing history cleared. Pending delivery and saved profiles are unchanged.";
            });
        }
    }

    public static CompletableFuture<String> profile(boolean start) {
        var current = instance;
        if (current == null)
            return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        if (!current.collecting()) return CompletableFuture.completedFuture("Diagnostics are stopping.");
        return current.worker.submit(() -> {
            if (start) {
                current.profile.start();
                return "Local JFR recording started; capture stops after two minutes. Use profile stop to save. JFR is never uploaded automatically.";
            }
            return "Local JFR saved: " + current.profile.stopAndSave(current.reportDirectory.resolve("profiles"))
                + ". Review its contents before sharing.";
        });
    }

    private boolean collecting() { return !closed; }

    private Map<String, String> currentContext() { return context(phase, screen, sprinting, moving, focused); }

    private Map<String, String> context(String phase, String screen, boolean sprinting, boolean moving, boolean focused) {
        Map<String, String> values = new HashMap<>(environment);
        values.put("phase", phase); values.put("screen", screen);
        values.put("workload", previousWorkload.name());
        var room=net.methanium.veiled.client.ClientRoomState.view();
        if(room!=null){values.put("room_surface",room.surface().name());values.put("startup_stage",room.stage().name());}
        var history=observation.history().snapshot();
        if(!history.isEmpty())values.put("navigation_reason",history.getLast().reason().name());
        var panorama=net.methanium.veiled.client.panorama.ClientPanoramaPresentation.room();
        values.put("panorama_state",net.methanium.veiled.client.panorama.ClientPanoramaPresentation.replacing()?"REPLACING":panorama.textures()==null?"FALLBACK":"READY");
        var operation=net.methanium.veiled.client.hosting.ClientHostedMapProgress.view();
        if(operation!=null)values.put("map_operation_stage",operation.phase().name());
        var voice=net.methanium.veiled.voice.ClientVoiceStatusBridge.local();
        values.put("voice_state",!voice.connected()?"DISCONNECTED":voice.disabled()?"DISABLED":voice.muted()?"MUTED":voice.talking()?"TALKING":"CONNECTED");
        values.put("voice_activation_mode",net.methanium.veiled.client.voice.SvcClientUiAdapter.activationMode());
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if(host!=null && host.context()!=null) {
            values.put("launch_mode",host.context().launch().mode().name());
            var advertisement=host.context().advertisement().get();
            if(advertisement!=null && host.state()!=net.methanium.veiled.client.hosting.HostController.State.RUNNING)
                values.put("selection_matches",Boolean.toString(advertisement.selection().equals(host.context().selectedMap())));
        }
        values.put("sprinting", Boolean.toString(sprinting)); values.put("moving", Boolean.toString(moving));
        values.put("focused", Boolean.toString(focused));
        Runtime runtime = Runtime.getRuntime();
        values.put("heap_used_bytes", Long.toString(runtime.totalMemory() - runtime.freeMemory()));
        values.put("heap_max_bytes", Long.toString(runtime.maxMemory()));
        long collections = 0, collectionMillis = 0;
        for (var collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            collections += Math.max(0, collector.getCollectionCount());
            collectionMillis += Math.max(0, collector.getCollectionTime());
        }
        values.put("gc_collections", Long.toString(collections));
        values.put("gc_collection_millis", Long.toString(collectionMillis));
        values.put("diagnostics_dropped", Long.toString(dropped.get()));
        values.put("frames_observed", Long.toString(framesObserved));
        values.put("eligible_frames_observed", Long.toString(eligibleFramesObserved));
        return values;
    }

    private void refreshEnvironment(Minecraft client) {
        if (!collecting()) return;
        try {
            var loader = FabricLoader.getInstance();
            Map<String, String> values = new HashMap<>();
            String buildId = build.getProperty("build", "development");
            values.put("release", release);
            values.put("build", buildId);
            values.put("minecraft", loader.getModContainer("minecraft").orElseThrow().getMetadata().getVersion().getFriendlyString());
            values.put("loader", loader.getModContainer("fabricloader").orElseThrow().getMetadata().getVersion().getFriendlyString());
            values.put("java", System.getProperty("java.version", "unknown"));
            values.put("java_vendor", System.getProperty("java.vendor", "unknown"));
            values.put("os", System.getProperty("os.name", "unknown"));
            values.put("arch", System.getProperty("os.arch", "unknown"));
            var device = RenderSystem.tryGetDevice();
            if (device != null) {
                var info = device.getDeviceInfo();
                values.put("gpu_vendor", info.vendorName()); values.put("gpu_name", info.name());
                values.put("gpu_driver", info.driverInfo()); values.put("graphics_backend", info.backendName());
            }
            values.put("window_width", Integer.toString(client.getWindow().getWidth()));
            values.put("window_height", Integer.toString(client.getWindow().getHeight()));
            values.put("render_distance", Integer.toString(client.options.getEffectiveRenderDistance()));
            values.put("vsync", Boolean.toString(client.options.enableVsync().get()));
            values.put("frame_limit", Integer.toString(client.options.framerateLimit().get()));
            values.put("fullscreen", Boolean.toString(client.options.fullscreen().get()));
            values.put("frame_budget_source", ClientFrameClassifier.targetPeriodNanos(
                client.options.framerateLimit().get() >= net.minecraft.client.Options.UNLIMITED_FRAMERATE_CUTOFF
                    ? 0 : client.options.framerateLimit().get(), client.options.enableVsync().get()) == 0 ? "unknown" : "configured_cap");
            if (!values.equals(environment)) {
                flushFrameWindows(System.nanoTime());
                configurationRevision++;
                environment = Map.copyOf(values);
                var numbers = new HashMap<String, Long>();
                numbers.put("configuration_revision", configurationRevision);
                if (!TelemetryHub.submit(net.methanium.veiled.telemetry.TelemetryIncident.info("client.environment", values,
                        new net.methanium.veiled.telemetry.TelemetryNumbers(numbers, Map.of())))) dropped.incrementAndGet();
            }
            lastEnvironmentRefresh = System.nanoTime();
        } catch (RuntimeException | LinkageError ignored) { dropped.incrementAndGet(); }
    }

    private void closeResources() {
        try { profile.close(); }
        finally { watchdog.close(); }
    }

    private static ClientFlightRecorder newRecorder() {
        return new ClientFlightRecorder(FRAME_CAPACITY, SPAN_CAPACITY, SLOW_FRAME_NANOS, 3.0);
    }

    private static void shutdown() {
        var current = instance;
        if (current == null) return;
        current.flushFrameWindows(System.nanoTime());
        TelemetryHub.close();
    }

    private static CompletableFuture<String> stopEvidenceQueue() {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics unavailable.");
        synchronized (current.lifecycleLock) {
            if (current.drain != null) return current.drain;
            current.closed = true;
            current.drain = current.worker.shutdown(() -> {
                current.closeResources();
                return "Diagnostics stopped.";
            });
            return current.drain;
        }
    }
}

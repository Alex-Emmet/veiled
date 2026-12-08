package net.methanium.veiled.client.diagnostics;

import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.session.*;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.client.atmosphere.RendererReloadDiagnostics;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.debug.client.*;
import net.methanium.veiled.telemetry.TelemetryHub;
import net.minecraft.client.Minecraft;

final class ClientFrameDiagnostics {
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
    private boolean hasFrameBoundary, renderThreadRegistered;
    private FrameWindowAccumulator.Coverage previousCoverage;
    private Object previousScreenObject;
    private long previousBudgetNanos;
    private volatile long framesObserved, eligibleFramesObserved;
    private Object previousLevel;
    private boolean previousEligible;
    private DiagnosticWorkload previousWorkload = DiagnosticWorkload.INELIGIBLE;
    private long previousSceneRevision, previousConnectionGeneration;
    private long previousRendererReload;
    private ClientDiagnosticObservation.Observation previousObservation;
    private boolean previousSprinting, previousMoving;
    private String previousPhase = "NO_MATCH", previousScreen = "menu";
    private final ClientDiagnosticEnvironment environment;
    private final ClientDiagnosticDelivery delivery;
    private final IncidentAdmission admission;
    private final UUID session;
    private final AtomicLong dropped;

    ClientFrameDiagnostics(ClientDiagnosticEnvironment environment, ClientDiagnosticDelivery delivery,
            IncidentAdmission admission, UUID session, AtomicLong dropped) {
        this.environment = environment;
        this.delivery = delivery;
        this.admission = admission;
        this.session = session;
        this.dropped = dropped;
        frameWindowStarted = environment.lastEnvironmentRefresh;
        frameWindowUnixMillis = System.currentTimeMillis();
    }

    void recordStage(DiagnosticStage stage, long duration, long units) { stageWindows.record(stage, duration, units); }
    void disconnect() { configurationChanging(System.nanoTime()); }

    void configurationChanging(long now) {
        flushFrameWindows(now);
        resetContinuity(now);
    }

    void reset() {
        stageWindows.drain();
        for (var window : frameWindows) window.drain();
        resetContinuity(System.nanoTime());
    }

    private void resetContinuity(long now) {
        for (var detector : sustainedFrames) detector.reset();
        if (previousObservation != null) previousObservation.recorder().suspend();
        hasFrameBoundary = false;
        previousEligible = false;
        previousLevel = previousScreenObject = null;
        previousObservation = null;
        previousCoverage = null;
        previousBudgetNanos = previousSceneRevision = previousConnectionGeneration = 0;
        previousWorkload = DiagnosticWorkload.INELIGIBLE;
        previousSprinting = previousMoving = false;
        previousPhase = "NO_MATCH";
        previousScreen = "menu";
        frameWindowStarted = now;
        frameWindowUnixMillis = System.currentTimeMillis();
    }
    void close() { watchdog.close(); }
    long framesObserved() { return framesObserved; }
    long eligibleFramesObserved() { return eligibleFramesObserved; }
    DiagnosticWorkload workload() { return previousWorkload; }

    void frameBoundary(Minecraft client, ClientDiagnosticObservation.Observation observed) {
        long now = System.nanoTime();
        if (!renderThreadRegistered) {
            TelemetryHub.registerThread(Thread.currentThread(), "render");
            renderThreadRegistered = true;
        }
        var coverage = ClientFrameClassifier.scene(client.getWindow().isIconified(), client.getWindow().isFocused(),
            client.gui.overlay() != null || client.level == null && client.gui.screen() == null,
            client.isPaused(), client.gui.screen() != null);
        int cap = client.options.framerateLimit().get();
        long budgetNanos = ClientFrameClassifier.targetPeriodNanos(
            cap >= net.minecraft.client.Options.UNLIMITED_FRAMERATE_CUTOFF ? 0 : cap, client.options.enableVsync().get());
        boolean eligible = coverage == FrameWindowAccumulator.Coverage.ACTIVE_WORLD || coverage == FrameWindowAccumulator.Coverage.ACTIVE_UI;
        watchdog.heartbeat(now, eligible);
        long rendererReload = RendererReloadDiagnostics.revision();
        if (rendererReload != previousRendererReload) {
            configurationChanging(now);
            previousRendererReload = rendererReload;
        }
        var workload = RoomDiagnosticScene.classify(client.gui.screen());
        long revision = RoomDiagnosticScene.revision();
        long connectionGeneration = net.methanium.veiled.client.session.ClientRoomSession.token().generation();
        boolean sameWindow = previousLevel == client.level && previousObservation == observed
            && previousWorkload == workload && previousSceneRevision == revision
            && previousConnectionGeneration == connectionGeneration
            && previousCoverage == coverage && previousScreenObject == client.gui.screen()
            && previousBudgetNanos == budgetNanos;
        if (hasFrameBoundary) {
            frameWindows[previousWorkload.ordinal()].add(now - lastFrameBoundary,
                ClientFrameClassifier.interval(previousCoverage, coverage, sameWindow), previousBudgetNanos, 1_000_000L);
            if (previousBudgetNanos != budgetNanos || previousObservation != observed
                    || previousConnectionGeneration != connectionGeneration || previousLevel != client.level)
                configurationChanging(now);
        }
        lastFrameBoundary = now;
        hasFrameBoundary = true;
        if (now - frameWindowStarted >= TimeUnit.MILLISECONDS.toNanos(TelemetryHub.policy().limits().intervalMillis()))
            flushFrameWindows(now);
        if (!sameWindow) {
            observed.recorder().suspend();
            previousEligible = false;
            previousLevel = client.level;
        }
        framesObserved++;
        if (eligible && previousEligible) eligibleFramesObserved++;
        var stall = observed.recorder().frame(now, eligible && previousEligible && sameWindow, workload);
        if (stall.isPresent() && admission.acquire(0x200000000L + workload.ordinal(), now)) {
            var incident = stall.get();
            var context = environment.context(previousPhase, previousScreen,
                previousSprinting, previousMoving, true, previousWorkload, observed.history(),
                dropped.get(), framesObserved, eligibleFramesObserved);
            delivery.enqueue(new DiagnosticReport(UUID.randomUUID(), session,
                System.currentTimeMillis(), now, DiagnosticReport.Kind.FRAME_STALL, null, null,
                incident.intervalNanos(), incident.baselineNanos(), context, observed.recorder().snapshot(), null, observed.history().snapshot()));
        }
        environment.focused = client.getWindow().isFocused();
        environment.sprinting = client.player != null && client.player.isSprinting();
        environment.moving = client.player != null && client.player.getDeltaMovement().lengthSqr() > 0.000001;
        var view = ClientGameState.view();
        environment.phase = view == null ? "NO_MATCH" : view.phase().name();
        environment.screen = client.gui.screen() != null ? "menu"
            : ClientMapEditorState.view() != null ? "editor" : eligible ? "world" : "loading";
        previousEligible = eligible;
        previousSprinting = environment.sprinting;
        previousMoving = environment.moving;
        previousPhase = environment.phase;
        previousScreen = environment.screen;
        previousWorkload = workload;
        previousSceneRevision = revision;
        previousConnectionGeneration = connectionGeneration;
        previousObservation = observed;
        previousCoverage = coverage;
        previousScreenObject = client.gui.screen();
        previousBudgetNanos = budgetNanos;
    }

    boolean flushFrameWindows(long now) {
        long started = frameWindowStarted;
        long unixMillis = frameWindowUnixMillis;
        long sequence = ++frameWindowSequence;
        frameWindowStarted = now;
        frameWindowUnixMillis = System.currentTimeMillis();
        var stages = stageWindows.drain();
        var batch = new ArrayList<net.methanium.veiled.telemetry.TelemetryRecord>();
        for (var stage : stages) {
            var numbers = new HashMap<String, Long>(Map.of("count", stage.count(), "sum_nanos", stage.sumNanos(),
                "maximum_nanos", stage.maximumNanos(), "units", stage.units(), "sequence", sequence,
                "window_duration_nanos", now - started, "configuration_revision", environment.configurationRevision));
            for (int i = 0; i < stage.histogram().size(); i++) numbers.put("duration_bucket_" + i, stage.histogram().get(i));
            batch.add(net.methanium.veiled.telemetry.TelemetryObservation.info("client.stage.window",
                Map.of("stage", stage.stage().name(), "histogram_schema", "log2_ns_v1"),
                new net.methanium.veiled.telemetry.TelemetryNumbers(numbers, Map.of())));
        }
        for (var workload : WORKLOADS) {
            var window = frameWindows[workload.ordinal()].drain();
            var sustained = sustainedFrames[workload.ordinal()].update(window);
            if (Arrays.stream(window.countByCoverage()).sum() == 0 && window.invalidIntervals() == 0) continue;
            if (sustained.canReportDegradation() && previousObservation != null && previousBudgetNanos > 0
                    && admission.acquire(0x300000000L + workload.ordinal(), now)) {
                var observed = previousObservation;
                delivery.enqueue(new DiagnosticReport(UUID.randomUUID(), session, System.currentTimeMillis(), now,
                    DiagnosticReport.Kind.FRAME_STALL, null, null, window.maximumActiveNanos(), 0,
                    Map.of("workload", workload.name(), "release", environment.release()), observed.recorder().snapshot(), null,
                    observed.history().snapshot(), DiagnosticReport.DetectorKind.SUSTAINED_BUDGET, previousBudgetNanos));
            }
            {
                var values = new HashMap<String, String>();
                values.put("component", "client");
                values.put("workload", workload.name());
                values.put("policy_version", "1");
                values.put("sustained_state", sustained.state().name());
                values.put("sustained_evidence", sustained.evidence().name());
                values.put("duration_histogram_schema", "frame_ns_v1");
                var numbers = new HashMap<String, Long>(Map.ofEntries(
                    Map.entry("sequence", sequence),
                    Map.entry("window_start_unix_ms", unixMillis),
                    Map.entry("window_duration_nanos", now - started),
                    Map.entry("active_frames", window.activeFrames()),
                    Map.entry("active_nanos", window.activeNanos()),
                    Map.entry("window_max_nanos", window.maximumActiveNanos()),
                    Map.entry("window_mean_nanos", window.activeFrames() == 0 ? 0 : window.activeNanos() / window.activeFrames()),
                    Map.entry("budgeted_frames", window.budgetedFrames()),
                    Map.entry("budgeted_nanos", window.budgetedNanos()),
                    Map.entry("over_budget_frames", window.overBudgetFrames()),
                    Map.entry("excess_budget_nanos", window.excessBudgetNanos()),
                    Map.entry("invalid_intervals", window.invalidIntervals()),
                    Map.entry("configuration_revision", environment.configurationRevision)));
                long[] counts = window.countByCoverage(), nanos = window.nanosByCoverage(), buckets = window.activeDurationBuckets();
                var coverage = FrameWindowAccumulator.Coverage.values();
                for (int i = 0; i < coverage.length; i++) {
                    var name = coverage[i].name().toLowerCase(Locale.ROOT);
                    numbers.put("coverage_" + name + "_frames", counts[i]);
                    numbers.put("coverage_" + name + "_nanos", nanos[i]);
                }
                for (int i = 0; i < buckets.length; i++) numbers.put("active_duration_bucket_" + i, buckets[i]);
                values.put("frame_budget_source", environment.snapshot().getOrDefault("frame_budget_source", "unknown"));
                batch.add(net.methanium.veiled.telemetry.TelemetryObservation.info("client.frame.window", values,
                    new net.methanium.veiled.telemetry.TelemetryNumbers(numbers, Map.of())));
            }
        }
        return delivery.measurements(batch);
    }

}

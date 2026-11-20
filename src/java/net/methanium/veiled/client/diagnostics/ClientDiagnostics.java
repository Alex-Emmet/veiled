package net.methanium.veiled.client.diagnostics;

import net.methanium.veiled.client.session.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.debug.client.*;
import net.minecraft.client.Minecraft;
import net.methanium.veiled.telemetry.TelemetryHub;

/**
 * Client adapter only. No domain state objects, player identifiers, content, or
 * server addresses cross the DiagnosticReport boundary.
 */
public final class ClientDiagnostics {
    private static volatile ClientDiagnostics instance;
    private final UUID session = UUID.randomUUID();
    private final AtomicLong dropped = new AtomicLong();
    private final ClientDiagnosticDelivery delivery;
    private volatile boolean acceptingOperations = true;
    private final ClientDiagnosticIncidentCapture incidents = new ClientDiagnosticIncidentCapture(session, dropped);
    private final ClientDiagnosticEnvironment environment = new ClientDiagnosticEnvironment();
    private final ClientFrameDiagnostics frames;
    private final ClientDiagnosticObservation observation = new ClientDiagnosticObservation();
    private long tickStarted;

    private ClientDiagnostics() {
        var loader = FabricLoader.getInstance();
        delivery = new ClientDiagnosticDelivery(loader.getGameDir().resolve("debug/veiled/client-diagnostics"), dropped);
        frames = new ClientFrameDiagnostics(environment, delivery, incidents.admission, session, dropped);
    }

    public static void initialize() {
        if (instance != null) return;
        instance = new ClientDiagnostics();
        TelemetryHub.evidenceDrain(ClientDiagnostics::stopEvidenceQueue);
        TelemetryHub.clientHealth(() -> {
            var current = instance;
            return net.methanium.veiled.telemetry.TelemetryObservation.info("client.collection.health", Map.of(),
                new net.methanium.veiled.telemetry.TelemetryNumbers(Map.of(
                    "frames_observed", current.frames.framesObserved(), "eligible_frames_observed", current.frames.eligibleFramesObserved(),
                    "failed_or_dropped_work", current.dropped.get(), "incident_occurrences", current.incidents.admission.occurrences(),
                    "suppressed_captures", current.incidents.admission.suppressed()), Map.of()));
        });
        ClientDiagnosticsCommands.register();
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            var current = instance;
            if (current != null) current.tickStarted = System.nanoTime();
        });
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> instance.refreshEnvironment(client));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if(!net.methanium.veiled.client.session.ClientRoomSession.currentConnection(handler.getConnection()))return;
            var current = instance;
            if (current != null) {
                current.observation.current().recorder().suspend();
                current.frames.disconnect();
                current.environment.phase = "NO_MATCH";
                current.environment.screen = "menu";
                current.environment.sprinting = current.environment.moving = false;
            }
        });
    }

    /** Register after Veiled's other END_CLIENT_TICK listeners. */
    public static void registerTickEnd() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var current = instance;
            if (current == null || !current.collecting()) return;
            finish(DiagnosticStage.CLIENT_TICK, current.tickStarted, 1);
            long now = System.nanoTime();
            if (now - current.environment.lastEnvironmentRefresh >= 1_000_000_000L || current.environment.snapshot().isEmpty()) {
                current.refreshEnvironment(client);
            }
        });
    }

    public static long start() { return System.nanoTime(); }

    public static final class WorkToken {
        private final ClientDiagnosticObservation.WorkToken delegate;

        private WorkToken(ClientDiagnosticObservation.WorkToken delegate) {
            this.delegate = delegate;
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
        var observed = current.observation.current();
        try {
            return current.acceptingOperations && current.collecting() ? new WorkToken(current.observation.begin(observed, operationId, start, current.currentContext())) : null;
        } catch (RuntimeException | LinkageError ignored) {
            current.dropped.incrementAndGet();
            return null;
        }
    }
    public static WorkToken beginWork(WorkToken permission) {
        var current=instance;
        if(current==null || permission==null || !current.acceptingOperations || !current.collecting())return null;
        return new WorkToken(current.observation.begin(permission.delegate));
    }

    public static long queueWaitNanos(WorkToken work, long startedNanos) {
        return work == null ? 0 : Math.max(0, startedNanos - work.delegate.startedNanos);
    }

    public static void completeWork(DiagnosticStage stage, WorkToken work, long units, WorkOutcome outcome,
            DiagnosticFailurePoint point, Throwable failure) {
        completeWork(stage, work, units, outcome, point, failure, Map.of(), Map.of());
    }
    public static void completeWork(DiagnosticStage stage, WorkToken work, long units, WorkOutcome outcome,
            DiagnosticFailurePoint point, Throwable failure, Map<String, String> attributes, Map<String, Long> measurements) {
        var current = instance;
        ClientDiagnosticObservation.completeWork(stage, current == null || work == null ? null : work.delegate,
            units, outcome, point, failure, attributes, measurements, current == null || work == null || work.delegate.observation != current.observation.current() ? null : current.frames,
            current == null ? null : current.dropped, () -> error(point, WorkOutcome.unwrap(failure), work));
    }

    public static void navigation(UiMark mark) {
        var current = instance;
        if (current == null) return;
        var observed = current.observation.current();
        if (current.collecting()) observed.history().add(mark);
    }

    public static void signal(DiagnosticSignal signal) { signal(signal, beginWork()); }

    public static void signal(DiagnosticSignal signal, WorkToken work) {
        var current = instance;
        if (current == null || work == null || signal == null || !current.collecting()) return;
        long now = System.nanoTime();
        try {
            if (!current.incidents.admission.acquire(0x100000000L + signal.ordinal(), now)) return;
            current.delivery.enqueue(new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(), now,
                DiagnosticReport.Kind.ANOMALY, null, null, 0, 0, work.delegate.context(),
                work.delegate.observation.recorder().snapshot(), signal, work.delegate.observation.history().snapshot()), true, work.delegate.trace);
        } catch (RuntimeException | LinkageError ignored) { current.dropped.incrementAndGet(); }
    }

    public static void finish(DiagnosticStage stage, long startedNanos, long actualWorkUnits) {
        var current = instance;
        if (current == null) return;
        var observed = current.observation.current();
        if (!current.collecting()) return;
        try {
            long duration = System.nanoTime() - startedNanos;
            observed.recorder().span(stage, startedNanos, duration, actualWorkUnits);
            current.frames.recordStage(stage, duration, actualWorkUnits);
        } catch (RuntimeException | LinkageError ignored) { current.dropped.incrementAndGet(); }
    }

    /** Entry-to-entry application intervals include frame pacing; this is not a GPU timer. */
    public static void frameBoundary(Minecraft client) {
        var current = instance;
        if (current == null || !current.collecting()) return;
        current.frames.frameBoundary(client, current.observation.current());
    }

    /** Capture unexpected faults at their recovery boundary, keeping existing game behavior. */
    public static void error(DiagnosticFailurePoint point, Throwable failure) {
        if (point == DiagnosticFailurePoint.CLIENT_CRASH) crash(failure);
        else error(point, failure, beginWork());
    }

    public static void error(DiagnosticFailurePoint point, Throwable failure, WorkToken work) {
        var current = instance;
        if (current == null || point == null || failure == null
                || work==null
                || failure instanceof VirtualMachineError || failure instanceof ThreadDeath) return;
        var observed = work.delegate.observation;
        if (!current.collecting()) return;
        try {
            if (SanitizedFailure.expected(failure) || !work.delegate.recordError()) return;
            long now = System.nanoTime();
            var report = current.incidents.capture(point, failure, now, work.delegate::context, observed);
            if (report == null) return;
            current.delivery.enqueue(report, true, work.delegate.trace);
        } catch (RuntimeException | LinkageError ignored) {
            current.dropped.incrementAndGet();
        }
    }

    public static void crash(Throwable failure) {
        var current = instance;
        if (current == null || failure == null || failure instanceof VirtualMachineError || failure instanceof ThreadDeath) return;
        var crashDeadline = net.methanium.veiled.telemetry.ShutdownDeadline.afterMillis(1000, System::nanoTime);
        var closing = TelemetryHub.activeCloseDeadline();
        var deadline = closing != null && closing.remainingNanos() < crashDeadline.remainingNanos() ? closing : crashDeadline;
        try {
            var report = current.incidents.terminal(failure, System.nanoTime(), current.environment.snapshot());
            if (report == null) return;
            try {
                var submission = TelemetryHub.submitPersisted(ClientIncidentProjector.terminal(report));
                long remaining = deadline.remainingNanos();
                if (remaining > 0) submission.persisted().get(remaining, TimeUnit.NANOSECONDS);
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            catch (ExecutionException | TimeoutException ignored) { }
            finally { current.delivery.retainTerminalLocally(report); }
        } catch (RuntimeException | LinkageError unavailable) { current.dropped.incrementAndGet(); }
    }

    public static CompletableFuture<String> exportLocal() {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        var observed = current.observation.current();
        if (!current.collecting()) return CompletableFuture.completedFuture("Diagnostics are stopping.");
        var report = new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(),
            System.nanoTime(), DiagnosticReport.Kind.MANUAL, null, null, 0, 0,
            current.currentContext(), observed.recorder().snapshot(), null, observed.history().snapshot());
        return current.delivery.enqueue(report);
    }

    /** Explicit destination check. No fake exception or gameplay history is created. */
    public static CompletableFuture<String> testUpload() {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        if (!current.collecting() || TelemetryHub.policy().dsn().isEmpty())
            return CompletableFuture.completedFuture("This build has no telemetry destination.");
        var report = new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(),
            System.nanoTime(), DiagnosticReport.Kind.TEST_UPLOAD, null, null, 0, 0,
            current.environment.snapshot(), new ClientFlightRecorder.Snapshot(List.of(), List.of()));
        return current.delivery.enqueue(report);
    }

    /** A report action is distinct from a local export and never enables collection. */
    public static CompletableFuture<String> reportIssue() {
        var current = instance;
        if (current == null || !current.collecting())
            return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        var observed = current.observation.current();
        var report = new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(),
            System.nanoTime(), DiagnosticReport.Kind.MANUAL, null, null, 0, 0,
            current.currentContext(), observed.recorder().snapshot(), null, observed.history().snapshot());
        return current.delivery.enqueue(report, true, null);
    }

    public static String status() {
        var current = instance;
        if (current == null) return "Diagnostics are unavailable.";
        var policy = TelemetryHub.policy();
        String destination = policy.dsn().isEmpty() ? "not configured" : java.net.URI.create(policy.dsn()).getHost();
        return "Diagnostics: " + (policy.privatePlaytest() ? "private-playtest, always enabled" : "development")
            + "; remote destination: " + destination + "; failed/dropped operations and suppressed errors: " + current.dropped.get()
            + "; incident occurrences: " + current.incidents.admission.occurrences() + "; suppressed captures: " + current.incidents.admission.suppressed()
            + "; delivery: " + TelemetryHub.status()
            + ". Local exports never upload. Technical reports exclude game content and raw logs.";
    }

    public static CompletableFuture<String> clearLocal() {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        return current.delivery.clearLocal(() -> {
            current.observation.reset();
            current.frames.reset();
        });
    }

    public static CompletableFuture<String> profile(boolean start) {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        return current.delivery.profile(start);
    }

    private boolean collecting() { return delivery.collecting(); }

    private Map<String, String> currentContext() {
        return environment.currentContext(frames.workload(), observation.current().history(), dropped.get(), frames.framesObserved(), frames.eligibleFramesObserved());
    }

    private void refreshEnvironment(Minecraft client) {
        if (collecting()) environment.refresh(client, () -> frames.configurationChanging(System.nanoTime()), dropped);
    }

    static void beginProducerShutdown() {
        var current = instance;
        if (current == null) return;
        current.acceptingOperations = false;
        current.frames.close();
    }

    static boolean flushFinalWindows() {
        var current = instance;
        return current == null || current.frames.flushFrameWindows(System.nanoTime());
    }

    static boolean closeEvidenceQueue(net.methanium.veiled.telemetry.CloseAttempt attempt) {
        var drain = stopEvidenceQueue();
        return attempt.await(drain) && "Diagnostics stopped.".equals(drain.getNow(""));
    }

    private static CompletableFuture<String> stopEvidenceQueue() {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics unavailable.");
        return current.delivery.shutdown(current.frames::close);
    }
}

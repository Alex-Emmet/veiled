package net.methanium.veiled.server.diagnostic;

import net.methanium.veiled.server.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.debug.client.IncidentAdmission;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.server.lifecycle.ActiveMatch;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.methanium.veiled.telemetry.SanitizedFailure;
import net.methanium.veiled.debug.performance.*;
import net.methanium.veiled.telemetry.*;
import net.minecraft.server.MinecraftServer;

/** One server lifetime. The sampler never asks the server thread to collect its own stalled stack. */
public final class ServerDiagnostics implements AutoCloseable {
    public record EditorPreparation(UUID operationId, long mapRevision) {}
    private enum Lifecycle { STARTING, RUNNING, STOPPING, STOPPED }
    private record Progress(Lifecycle lifecycle, long tick, PerformanceStage stage, long entered, long started, long completed) {}
    private record Stall(UUID id, long started) {}
    private final MinecraftServer server;
    private final String instance = UUID.randomUUID().toString();
    private final AtomicReference<Progress> progress = new AtomicReference<>(
        new Progress(Lifecycle.STARTING, 0, PerformanceStage.SERVER_TICK, System.nanoTime(), 0, 0));
    private final ScheduledExecutorService sampler = Executors.newSingleThreadScheduledExecutor(task -> {
        var thread = new Thread(task, "Veiled-Server-Watchdog"); thread.setDaemon(true); return thread;
    });
    private record FailureKey(PerformanceStage stage, SanitizedFailure.Site site) { }
    private record MatchContext(MatchPhase phase, long tick, OptionalLong publicRevision, long mapRevision) {}
    private final IncidentAdmission admission = new IncidentAdmission();
    private final IncidentAdmission watchdogAdmission = new IncidentAdmission();
    private final java.util.concurrent.atomic.AtomicLong admitted = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong rejected = new java.util.concurrent.atomic.AtomicLong();
    private final AtomicReference<Stall> stall = new AtomicReference<>();

    public ServerDiagnostics(MinecraftServer server) {
        this.server = server;
        TelemetryHub.serverHealth(instance, this::health);
        long poll = WatchdogPolicy.DEFAULT.pollInterval().toNanos();
        sampler.scheduleAtFixedRate(this::sample, poll, poll, TimeUnit.NANOSECONDS);
    }

    public void running() { lifecycle(Lifecycle.RUNNING); }
    public void stopping() { lifecycle(Lifecycle.STOPPING); }
    private void lifecycle(Lifecycle state) {
        long now = System.nanoTime();
        progress.set(new Progress(state, server.getTickCount(), PerformanceStage.SERVER_TICK, now, now, now));
    }
    public void started() {
        var previous = progress.get(); long now = System.nanoTime();
        progress.set(new Progress(previous.lifecycle(), server.getTickCount(), PerformanceStage.SERVER_TICK, now, now, previous.completed()));
    }
    public void completed() {
        var previous = progress.get(); long now = System.nanoTime();
        progress.set(new Progress(previous.lifecycle(), previous.tick(), PerformanceStage.SERVER_TICK, now, previous.started(), now));
    }

    public Scope enter(PerformanceStage stage) {
        try {
            var previous = progress.get(); long now = System.nanoTime();
            var scope = new Scope(stage, now, previous);
            progress.set(new Progress(previous.lifecycle(), previous.tick(), stage, now, previous.started(), previous.completed()));
            return scope;
        } catch (RuntimeException | LinkageError ignored) { return null; }
    }

    public final class Scope implements AutoCloseable {
        private final PerformanceStage stage;
        private final long started;
        private final Progress parent;
        Scope(PerformanceStage stage, long started, Progress parent) { this.stage = stage; this.started = started; this.parent = parent; }
        @Override public void close() {
            var current = progress.get();
            progress.set(new Progress(current.lifecycle(), current.tick(), parent.stage(), parent.entered(), current.started(), current.completed()));
            try { PerformanceRegistry.shared.record(stage, System.nanoTime() - started); }
            catch (RuntimeException | LinkageError ignored) { }
        }
    }

    public void failure(PerformanceStage stage, Throwable failure) {
        failure(stage, failure, null);
    }

    public void failure(PerformanceStage stage, Throwable failure, UUID match) {
        failure(stage, failure, match, null, null);
    }

    public void matchTickFailure(ActiveMatch match, long tick, Throwable failure) {
        try {
            var session = match.session();
            var publisher = session.host() instanceof MinecraftMatchHost host ? host.viewPublisher() : null;
            var snapshot = new MatchContext(session.phase(), tick, publisher == null
                ? OptionalLong.empty() : publisher.publicRevisionForDiagnostics(), match.runtimeMap().definition().revision());
            failure(PerformanceStage.SERVER_ACTIVE_MATCH, failure, session.matchId().value(), snapshot, null);
        } catch (RuntimeException | LinkageError ignored) { }
    }

    public void editorPreparationFailure(Throwable failure, EditorPreparation editor) {
        failure(PerformanceStage.SERVER_EDITOR_PREPARATION_EXECUTION, failure, null, null, editor);
    }

    private void failure(PerformanceStage stage, Throwable failure, UUID match, MatchContext snapshot, EditorPreparation editor) {
        try {
            if (failure instanceof VirtualMachineError || failure instanceof ThreadDeath || SanitizedFailure.expected(failure) || !admission.acquire(new FailureKey(stage, SanitizedFailure.site(failure)), System.nanoTime())) return;
            var sanitized = SanitizedFailure.capture(failure);
            var context = new HashMap<>(Map.of("stage", stage.name(), "server_instance_id", instance));
            if (match != null) context.put("match_id", match.toString());
            var numbers = new HashMap<String, Long>();
            if (snapshot != null) {
                context.put("mechanical_phase", snapshot.phase().name());
                numbers.put("tick", snapshot.tick());
                numbers.put("map_revision", snapshot.mapRevision());
                snapshot.publicRevision().ifPresent(revision -> numbers.put("public_view_revision", revision));
            }
            if (editor != null) {
                context.put("operation_id", editor.operationId().toString());
                numbers.put("map_revision", editor.mapRevision());
            }
            if (TelemetryHub.submit(new TelemetryIncident(UUID.randomUUID(), System.currentTimeMillis(), "server.failure", TelemetryIncident.Level.ERROR,
                IncidentKind.ERROR, CaptureOrigin.HANDLED_FAILURE, context, new TelemetryNumbers(numbers, Map.of()),
                List.of("server.failure", stage.name(), "{{ default }}"), sanitized.incidentFailures(), null, null)))
                admitted.incrementAndGet();
            else rejected.incrementAndGet();
        } catch (RuntimeException | LinkageError ignored) { }
    }

    public void resolutionFailure(UUID match, net.methanium.veiled.game.mechanics.resolution.ResolutionObserver.Failure failure) {
        Throwable cause = failure.cause();
        if (cause instanceof VirtualMachineError || cause instanceof ThreadDeath) return;
        var identity = new FailureKey(PerformanceStage.RULE_RESOLUTION, cause == null
            ? new SanitizedFailure.Site(failure.kind().name(), List.of()) : SanitizedFailure.site(cause));
        if (!admission.acquire(identity, System.nanoTime())) return;
        var causes = cause == null ? List.<TelemetryIncident.Failure>of() : SanitizedFailure.capture(cause).incidentFailures();
        var context = Map.of("server_instance_id", instance, "match_id", match.toString(),
            "stage", PerformanceStage.RULE_RESOLUTION.name(), "failure_kind", failure.kind().name());
        var numbers = new TelemetryNumbers(Map.of("cascade_candidates", failure.cascadeCandidates(), "cascade_events", failure.cascadeEvents(),
            "pending_batches", (long) failure.pendingBatches(), "pending_effects", (long) failure.pendingEffects(),
            "prompt_candidates", (long) failure.promptCandidates()), Map.of());
        var grouping = cause == null ? List.of("server.resolution.failure", failure.kind().name())
            : List.of("server.resolution.failure", failure.kind().name(), "{{ default }}");
        if (TelemetryHub.submit(new TelemetryIncident(UUID.randomUUID(), System.currentTimeMillis(), "server.resolution.failure",
                TelemetryIncident.Level.ERROR, IncidentKind.ERROR, CaptureOrigin.HANDLED_FAILURE, context, numbers, grouping, causes, null, null)))
            admitted.incrementAndGet();
        else rejected.incrementAndGet();
    }

    private void sample() {
        try {
            var current = progress.get(); long now = System.nanoTime();
            long threshold = WatchdogPolicy.DEFAULT.serverUnresponsiveAfter().toNanos();
            boolean stalled = current.lifecycle() == Lifecycle.RUNNING && !server.isPaused()
                && now - current.completed() >= threshold;
            if (!stalled) {
                settleStall(now, shuttingDown(progress.get()) ? "shutdown" : "recovered");
                return;
            }
            if (stall.get() != null) return;
            if (!watchdogAdmission.acquire(0, now)) return;
            var thread = server.getRunningThread();
            var frames = TelemetryHub.watchdogFrames(thread);
            var id = UUID.randomUUID();
            if (TelemetryHub.submit(new TelemetryIncident(id, System.currentTimeMillis(), "server.watchdog.stalled", TelemetryIncident.Level.WARNING,
                    IncidentKind.WATCHDOG, CaptureOrigin.WATCHDOG_SAMPLE, Map.of("operation_id", id.toString(), "server_instance_id", instance, "stage", current.stage().name(), "thread_state", thread.getState().name()),
                    new TelemetryNumbers(Map.of("tick", current.tick(), "heartbeat_age_ns", now - current.completed(), "stage_age_ns", now - current.entered()), Map.of()),
                    List.of("server.watchdog.stalled", current.stage().name()), List.of(new TelemetryIncident.Failure("ServerUnresponsive", frames)), null, null))) {
                stall.set(new Stall(id, current.completed()));
                if (shuttingDown(progress.get())) settleStall(System.nanoTime(), "shutdown");
            }
        } catch (RuntimeException | LinkageError failure) { failure(PerformanceStage.SERVER_TICK, failure); }
    }

    private static boolean shuttingDown(Progress progress) {
        return progress.lifecycle() == Lifecycle.STOPPING || progress.lifecycle() == Lifecycle.STOPPED;
    }

    private void settleStall(long now, String outcome) {
        var previous = stall.getAndSet(null);
        if (previous == null) return;
        TelemetryHub.submit(TelemetryObservation.info("server.watchdog.settled",
            Map.of("operation_id", previous.id().toString(), "server_instance_id", instance, "watchdog_outcome", outcome),
            new TelemetryNumbers(Map.of("operation_ns", now - previous.started()), Map.of())));
    }

    private TelemetryObservation health() {
        return TelemetryObservation.info("server.health", Map.of("server_instance_id", instance),
            new TelemetryNumbers(Map.of("occurrences", admission.occurrences(), "suppressed", admission.suppressed(),
                "suppressed_repeats", admission.suppressedRepeats(), "suppressed_budget", admission.suppressedBudget(),
                "admitted", admitted.get(), "rejected", rejected.get(), "watchdog_occurrences", watchdogAdmission.occurrences(),
                "watchdog_suppressed", watchdogAdmission.suppressed()), Map.of()));
    }

    @Override public void close() {
        lifecycle(Lifecycle.STOPPED);
        sampler.shutdownNow();
        TelemetryHub.serverHealth(instance, null);
        try {
            settleStall(System.nanoTime(), "shutdown");
            TelemetryHub.submit(health());
        }
        catch (RuntimeException | LinkageError failure) { TelemetryHub.schemaRejected(); }
    }

    public static PerformanceStage stage(String name) {
        return PerformanceStage.valueOf("SERVER_" + name.replace('-', '_').toUpperCase(Locale.ROOT));
    }
}

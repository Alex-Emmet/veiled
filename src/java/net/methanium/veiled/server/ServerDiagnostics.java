package net.methanium.veiled.server;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.debug.client.IncidentAdmission;
import net.methanium.veiled.debug.client.SanitizedFailure;
import net.methanium.veiled.debug.performance.*;
import net.methanium.veiled.telemetry.*;
import net.minecraft.server.MinecraftServer;

/** One server lifetime. The sampler never asks the server thread to collect its own stalled stack. */
final class ServerDiagnostics implements AutoCloseable {
    private enum Lifecycle { STARTING, RUNNING, STOPPING, STOPPED }
    private record Progress(Lifecycle lifecycle, long tick, PerformanceStage stage, long entered, long started, long completed) {}
    private final MinecraftServer server;
    private final String instance = UUID.randomUUID().toString();
    private final AtomicReference<Progress> progress = new AtomicReference<>(
        new Progress(Lifecycle.STARTING, 0, PerformanceStage.SERVER_TICK, System.nanoTime(), 0, 0));
    private final ScheduledExecutorService sampler = Executors.newSingleThreadScheduledExecutor(task -> {
        var thread = new Thread(task, "Veiled-Server-Watchdog"); thread.setDaemon(true); return thread;
    });
    private final IncidentAdmission admission = new IncidentAdmission();
    private UUID stall;
    private long stallStarted;

    ServerDiagnostics(MinecraftServer server) {
        this.server = server;
        sampler.scheduleAtFixedRate(this::sample, 1, 1, TimeUnit.SECONDS);
    }

    void running() { lifecycle(Lifecycle.RUNNING); }
    void stopping() { lifecycle(Lifecycle.STOPPING); }
    private void lifecycle(Lifecycle state) {
        long now = System.nanoTime();
        progress.set(new Progress(state, server.getTickCount(), PerformanceStage.SERVER_TICK, now, now, now));
    }
    void started() {
        var previous = progress.get(); long now = System.nanoTime();
        progress.set(new Progress(previous.lifecycle(), server.getTickCount(), PerformanceStage.SERVER_TICK, now, now, previous.completed()));
    }
    void completed() {
        var previous = progress.get(); long now = System.nanoTime();
        progress.set(new Progress(previous.lifecycle(), previous.tick(), PerformanceStage.SERVER_TICK, now, previous.started(), now));
    }

    Scope enter(PerformanceStage stage) {
        try {
            var previous = progress.get(); long now = System.nanoTime();
            var scope = new Scope(stage, now, previous);
            progress.set(new Progress(previous.lifecycle(), previous.tick(), stage, now, previous.started(), previous.completed()));
            return scope;
        } catch (RuntimeException | LinkageError ignored) { return null; }
    }

    final class Scope implements AutoCloseable {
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

    void failure(PerformanceStage stage, Throwable failure) {
        failure(stage, failure, null);
    }

    void failure(PerformanceStage stage, Throwable failure, UUID match) {
        try {
            if (failure instanceof VirtualMachineError || !admission.acquire(stage.ordinal() + 1L, System.nanoTime())) return;
            var sanitized = SanitizedFailure.capture(failure);
            var causes = new ArrayList<TelemetryIncident.Failure>();
            for (var cause : sanitized.causes().reversed()) {
                var frames = cause.frames().reversed().stream().map(frame ->
                    new TelemetryIncident.Frame(frame.declaringClass(), frame.method(), frame.sourceFile(), frame.line())).toList();
                causes.add(new TelemetryIncident.Failure(cause.type(), frames));
            }
            var context = new HashMap<>(Map.of("stage", stage.name(), "server_instance_id", instance));
            if (match != null) context.put("match_id", match.toString());
            TelemetryHub.submit(new TelemetryIncident(UUID.randomUUID(), System.currentTimeMillis(), "server.failure", TelemetryIncident.Level.ERROR,
                context, TelemetryNumbers.EMPTY,
                List.of("server.failure", stage.name(), "{{ default }}"), causes, null));
        } catch (RuntimeException | LinkageError ignored) { }
    }

    private void sample() {
        try {
            var current = progress.get(); long now = System.nanoTime();
            // Initial policy uses the existing collection interval, not an invented frame or tick budget.
            long threshold = TimeUnit.MILLISECONDS.toNanos(TelemetryHub.policy().limits().intervalMillis());
            boolean stalled = current.lifecycle() == Lifecycle.RUNNING && !server.isPaused()
                && now - current.completed() >= threshold;
            if (!stalled) {
                if (stall != null) {
                    TelemetryHub.submit(TelemetryIncident.info("server.watchdog.recovered",
                        Map.of("operation_id", stall.toString(), "server_instance_id", instance),
                        new TelemetryNumbers(Map.of("operation_ns", now - stallStarted), Map.of())));
                    stall = null;
                }
                return;
            }
            if (stall != null) return;
            if (!admission.acquire(0, now)) return;
            var thread = server.getRunningThread();
            var frames = new ArrayList<TelemetryIncident.Frame>();
            for (var frame : thread.getStackTrace()) {
                String file = frame.getFileName();
                if (file == null || !file.matches("[A-Za-z0-9_.$-]{1,120}\\.(java|kt)")) file = "";
                frames.add(new TelemetryIncident.Frame(frame.getClassName(), frame.getMethodName(), file, frame.getLineNumber()));
                if (frames.size() == 32) break;
            }
            Collections.reverse(frames);
            var id = UUID.randomUUID();
            if (TelemetryHub.submit(new TelemetryIncident(id, System.currentTimeMillis(), "server.watchdog.stalled", TelemetryIncident.Level.WARNING,
                    Map.of("operation_id", id.toString(), "server_instance_id", instance, "stage", current.stage().name(), "thread_state", thread.getState().name()),
                    new TelemetryNumbers(Map.of("tick", current.tick(), "heartbeat_age_ns", now - current.completed(), "stage_age_ns", now - current.entered()), Map.of()),
                    List.of("server.watchdog.stalled", current.stage().name()), List.of(new TelemetryIncident.Failure("ServerUnresponsive", frames)), null))) {
                stall = id; stallStarted = current.completed();
            }
        } catch (RuntimeException | LinkageError failure) { failure(PerformanceStage.SERVER_TICK, failure); }
    }

    @Override public void close() { lifecycle(Lifecycle.STOPPED); sampler.shutdownNow(); }

    static PerformanceStage stage(String name) {
        return PerformanceStage.valueOf("SERVER_" + name.replace('-', '_').toUpperCase(Locale.ROOT));
    }
}

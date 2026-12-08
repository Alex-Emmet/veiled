package net.methanium.veiled.client.diagnostics;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.client.atmosphere.RendererReloadDiagnostics;
import net.methanium.veiled.debug.client.IncidentAdmission;
import net.methanium.veiled.telemetry.TelemetryHub;
import net.methanium.veiled.telemetry.TelemetryIncident;
import net.methanium.veiled.telemetry.TelemetryObservation;
import net.methanium.veiled.telemetry.TelemetryNumbers;
import net.methanium.veiled.telemetry.CaptureOrigin;
import net.methanium.veiled.telemetry.IncidentKind;
import net.methanium.veiled.telemetry.WatchdogPolicy;

/** Samples independently. A stalled render thread never has to service the watchdog's queue. */
final class ClientWatchdog implements AutoCloseable {
    private final java.util.concurrent.ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        var thread = new Thread(task, "Veiled-Client-Watchdog"); thread.setDaemon(true); return thread;
    });
    private final IncidentAdmission admission = new IncidentAdmission();
    private volatile long heartbeat;
    private volatile boolean interactive;
    private volatile Thread renderThread;
    private long stallStarted, stallReload;
    private boolean reported;

    ClientWatchdog() {
        long poll = WatchdogPolicy.DEFAULT.pollInterval().toNanos();
        worker.scheduleAtFixedRate(this::sample, poll, poll, TimeUnit.NANOSECONDS);
    }
    void heartbeat(long now, boolean active) {
        renderThread = Thread.currentThread(); heartbeat = now; interactive = active;
    }
    private void sample() {
        try {
            long now = System.nanoTime(), last = heartbeat;
            var thread = renderThread;
            var reload = RendererReloadDiagnostics.progress();
            if (reload != null) {
                thread = reload.owner();
                last = Math.max(last, reload.operationStartedNanos());
            }
            long operation = reload == null ? 0 : reload.operation();
            if (operation == 0 && stallStarted != 0 && stallReload != 0 && last <= stallStarted) return;

            long age = now - last;
            boolean stalled = (interactive || reload != null) && thread != null
                && age >= WatchdogPolicy.DEFAULT.clientUnresponsiveAfter().toNanos();
            if (stallStarted != 0 && (!stalled || stallReload != operation)) {
                if (reported) {
                    TelemetryHub.submit(TelemetryObservation.info("client.watchdog.recovered",
                        Map.of(), new TelemetryNumbers(Map.of("duration_nanos", now - stallStarted,
                            "renderer_reload_operation", stallReload), Map.of())));
                }
                stallStarted = 0;
                reported = false;
            }
            if (!stalled) return;
            if (stallStarted == 0) {
                stallStarted = last;
                stallReload = operation;
            }
            if (reported || !admission.acquire(operation, now)) return;
            var frames = TelemetryHub.watchdogFrames(thread);
            var attributes = reload != null
                ? Map.of("renderer_reload_phase", reload.phase(), "renderer_reload_trigger", reload.trigger())
                : Map.<String, String>of();
            reported = TelemetryHub.submit(new TelemetryIncident(UUID.randomUUID(), System.currentTimeMillis(), "client.watchdog.stalled",
                TelemetryIncident.Level.WARNING, IncidentKind.WATCHDOG, CaptureOrigin.WATCHDOG_SAMPLE, attributes,
                new TelemetryNumbers(Map.of("heartbeat_age_nanos", age, "renderer_reload_operation", operation), Map.of()), List.of(),
                List.of(new TelemetryIncident.Failure("MainLoopUnresponsive", frames)), null, null));
        } catch (RuntimeException | LinkageError ignored) {
            // A diagnostic failure must not stop subsequent watchdog samples.
        }
    }
    @Override public void close() { worker.shutdownNow(); }
}

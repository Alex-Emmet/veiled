package net.methanium.veiled.client.diagnostics;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.debug.client.IncidentAdmission;
import net.methanium.veiled.telemetry.TelemetryHub;
import net.methanium.veiled.telemetry.TelemetryIncident;

/** Samples independently. A stalled render thread never has to service the watchdog's queue. */
final class ClientWatchdog implements AutoCloseable {
    private final java.util.concurrent.ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        var thread = new Thread(task, "Veiled-Client-Watchdog"); thread.setDaemon(true); return thread;
    });
    private final IncidentAdmission admission = new IncidentAdmission();
    private volatile long heartbeat;
    private volatile boolean interactive;
    private volatile Thread renderThread;
    private long stallStarted;

    ClientWatchdog() { worker.scheduleAtFixedRate(this::sample, 1, 1, TimeUnit.SECONDS); }
    void heartbeat(long now, boolean active) {
        renderThread = Thread.currentThread(); heartbeat = now; interactive = active;
    }
    private void sample() {
        try {
            long now = System.nanoTime(), last = heartbeat;
            var thread = renderThread;
            long age = now - last;
            if (!interactive || thread == null || age < TimeUnit.SECONDS.toNanos(5)) {
                if (stallStarted != 0) {
                    TelemetryHub.submit(TelemetryIncident.info("client.watchdog.recovered",
                        Map.of("duration_nanos", Long.toString(now - stallStarted))));
                    stallStarted = 0;
                }
                return;
            }
            if (stallStarted == 0) stallStarted = last;
            if (!admission.acquire(0, now)) return;
            var frames = new ArrayList<TelemetryIncident.Frame>();
            for (var frame : thread.getStackTrace()) {
                String file = frame.getFileName();
                if (file == null || !file.matches("[A-Za-z0-9_.$-]{1,120}\\.(java|kt)")) file = "";
                frames.add(new TelemetryIncident.Frame(frame.getClassName(), frame.getMethodName(), file, frame.getLineNumber()));
                if (frames.size() == 32) break;
            }
            java.util.Collections.reverse(frames);
            TelemetryHub.submit(new TelemetryIncident(UUID.randomUUID(), System.currentTimeMillis(), "client.watchdog.stalled",
                TelemetryIncident.Level.WARNING, Map.of("heartbeat_age_nanos", Long.toString(age)),
                List.of(new TelemetryIncident.Failure("MainLoopUnresponsive", frames)), null));
        } catch (RuntimeException | LinkageError ignored) {
            // A diagnostic failure must not stop subsequent watchdog samples.
        }
    }
    @Override public void close() { worker.shutdownNow(); }
}

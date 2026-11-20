package net.methanium.veiled.client.diagnostics;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.debug.client.*;
import net.methanium.veiled.telemetry.TelemetryHub;
import net.methanium.veiled.telemetry.ShutdownDeadline;
import net.methanium.veiled.telemetry.TraceLink;

final class ClientDiagnosticDelivery {
    private final Path reportDirectory;
    private final DiagnosticReportStore store;
    private final AtomicLong dropped;
    private final DiagnosticWorkQueue worker;
    private final LocalDiagnosticProfile profile = new LocalDiagnosticProfile();
    private final Object lifecycleLock = new Object();
    private volatile boolean closed;
    private CompletableFuture<String> drain;

    ClientDiagnosticDelivery(Path reportDirectory, AtomicLong dropped) {
        this.reportDirectory = reportDirectory;
        this.dropped = dropped;
        store = new DiagnosticReportStore(reportDirectory, 16);
        worker = new DiagnosticWorkQueue(4, dropped::incrementAndGet);
    }

    boolean collecting() { return !closed; }

    boolean measurements(java.util.List<net.methanium.veiled.telemetry.TelemetryRecord> batch) {
        boolean accepted = true;
        for (var observation : batch) {
            if (!TelemetryHub.submit(observation)) {
                dropped.incrementAndGet();
                accepted = false;
            }
        }
        return accepted;
    }

    CompletableFuture<String> enqueue(DiagnosticReport report) {
        return enqueue(report, report.kind() != DiagnosticReport.Kind.MANUAL, null);
    }

    CompletableFuture<String> enqueue(DiagnosticReport report, boolean remote, TraceLink trace) {
        if (!collecting()) return CompletableFuture.completedFuture("Diagnostics are stopping.");
        return worker.submit(() -> {
            byte[] bytes = DiagnosticJson.encode(report).getBytes(StandardCharsets.UTF_8);
            String local = saveLocal(report, bytes);
            boolean queued = false;
            if (remote && !TelemetryHub.policy().dsn().isEmpty()) {
                var incident = ClientIncidentProjector.project(report, bytes, trace);
                if (report.kind() == DiagnosticReport.Kind.TEST_UPLOAD) {
                    var receipt = TelemetryHub.submitPersisted(incident);
                    if (!receipt.admitted()) return local + " Destination check telemetry admission was rejected.";
                    var deadline = ShutdownDeadline.afterMillis(TelemetryHub.policy().limits().shutdownMillis(), System::nanoTime);
                    try {
                        if (receipt.persisted().get(deadline.remainingNanos(), TimeUnit.NANOSECONDS))
                            return local + " Destination check persisted locally. HTTP acceptance is unconfirmed.";
                    } catch (TimeoutException | ExecutionException ignored) { }
                    return local + " Destination check was admitted. Local persistence is unconfirmed.";
                }
                queued = TelemetryHub.submit(incident);
            }
            return local + (queued ? " Submitted to telemetry." : " No upload submitted.");
        });
    }

    void retainTerminalLocally(DiagnosticReport report) {
        synchronized (lifecycleLock) {
            if (closed) return;
            worker.terminal(() -> {
                byte[] bytes = DiagnosticJson.encode(report).getBytes(StandardCharsets.UTF_8);
                return saveLocal(report, bytes);
            });
        }
    }

    private String saveLocal(DiagnosticReport report, byte[] bytes) {
        try { return "Diagnostic report saved locally: " + store.write(report, bytes); }
        catch (java.io.IOException | RuntimeException failure) {
            dropped.incrementAndGet();
            return "Local report could not be saved.";
        }
    }

    CompletableFuture<String> clearLocal(Runnable resetObservation) {
        synchronized (lifecycleLock) {
            if (closed) return CompletableFuture.completedFuture("Diagnostics are stopping.");
            resetObservation.run();
            return worker.submit(() -> {
                store.clear();
                return "Retained JSON reports and timing history cleared. Pending delivery and saved profiles are unchanged.";
            });
        }
    }

    CompletableFuture<String> profile(boolean start) {
        if (!collecting()) return CompletableFuture.completedFuture("Diagnostics are stopping.");
        return worker.submit(() -> {
            if (start) {
                profile.start();
                return "Local JFR recording started; capture stops after two minutes. Use profile stop to save. JFR is never uploaded automatically.";
            }
            return "Local JFR saved: " + profile.stopAndSave(reportDirectory.resolve("profiles"))
                + ". Review its contents before sharing.";
        });
    }

    CompletableFuture<String> shutdown(Runnable closeResources) {
        synchronized (lifecycleLock) {
            if (drain != null) return drain;
            closed = true;
            drain = worker.shutdown(() -> {
                try { profile.close(); }
                finally { closeResources.run(); }
                return "Diagnostics stopped.";
            });
            return drain;
        }
    }
}

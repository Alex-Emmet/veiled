package net.methanium.veiled.client.diagnostics;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.debug.client.*;
import net.methanium.veiled.telemetry.TelemetryHub;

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

    void measurements(java.util.List<net.methanium.veiled.telemetry.TelemetryIncident> batch) {
        if (!batch.isEmpty()) worker.submit(() -> {
            for (var incident : batch) if (!TelemetryHub.submit(incident)) dropped.incrementAndGet();
            return "Measurement batch processed.";
        }).thenAccept(result -> {
            if (DiagnosticWorkQueue.REJECTED.equals(result) || DiagnosticWorkQueue.DISCARDED.equals(result)
                    || DiagnosticWorkQueue.FAILED.equals(result)) dropped.addAndGet(batch.size());
        });
    }

    CompletableFuture<String> enqueue(DiagnosticReport report, boolean crash) {
        return enqueue(report, crash, report.kind() != DiagnosticReport.Kind.MANUAL);
    }

    CompletableFuture<String> enqueue(DiagnosticReport report, boolean crash, boolean remote) {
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

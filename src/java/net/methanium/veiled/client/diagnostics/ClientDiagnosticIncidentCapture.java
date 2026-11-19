package net.methanium.veiled.client.diagnostics;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import net.methanium.veiled.debug.client.*;

final class ClientDiagnosticIncidentCapture {
    final IncidentAdmission admission = new IncidentAdmission();
    private final UUID session;
    private final AtomicLong dropped;
    private boolean crashReported;

    ClientDiagnosticIncidentCapture(UUID session, AtomicLong dropped) {
        this.session = session;
        this.dropped = dropped;
    }

    DiagnosticReport capture(DiagnosticFailurePoint point, Throwable failure, long now,
            Supplier<Map<String, String>> context, ClientDiagnosticObservation.Observation observed) {
        if (!admitError(point, failure, now)) return null;
        return new DiagnosticReport(UUID.randomUUID(), session, System.currentTimeMillis(), now,
            DiagnosticReport.Kind.ERROR, point, SanitizedFailure.capture(failure), 0, 0,
            context.get(), observed.recorder().snapshot(), null, observed.history().snapshot());
    }

    private synchronized boolean admitError(DiagnosticFailurePoint point, Throwable failure, long now) {
        if (point == DiagnosticFailurePoint.CLIENT_CRASH) {
            if (crashReported) { dropped.incrementAndGet(); return false; }
            crashReported = true;
            return true;
        }
        return admission.acquire(IncidentAdmission.fingerprint(point, failure), now);
    }
}

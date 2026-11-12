package net.methanium.veiled.client.diagnostics;

import io.sentry.Sentry;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.debug.client.*;
import net.methanium.veiled.telemetry.TelemetryIncident;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The root adapter projects data only. It cannot construct an SDK client or open a connection. */
class SentryDiagnosticTransportTest {
    private static final String PRIVATE_MESSAGE = "private-message-should-not-be-exported";
    private static final String PRIVATE_PATH = "private-source-user";

    @Test void anomalyKeepsTypedHistoryInItsOwnAttachment() {
        var signal = DiagnosticSignal.UNEXPECTED_SCREEN_REPAIR;
        var mark = new UiMark(10, NavigationReason.RECONCILE, DiagnosticWorkload.WORLD,
            DiagnosticWorkload.ROLE_BOOK, true, false, false);
        var report = new DiagnosticReport(UUID.randomUUID(), UUID.randomUUID(), System.currentTimeMillis(), 20,
            DiagnosticReport.Kind.ANOMALY, null, null, 0, 0, Map.of("workload", "ROLE_BOOK"),
            new ClientFlightRecorder.Snapshot(List.of(), List.of()), signal, List.of(mark));
        var projected = SentryDiagnosticTransport.project(report, json(report));
        assertEquals(TelemetryIncident.Level.WARNING, projected.level());
        assertEquals("client.anomaly", projected.category());
        assertEquals(signal.name(), projected.context().get("signal"));
        assertEquals(report.fingerprint(), projected.context().get("fingerprint"));
        assertEquals(List.of(report.fingerprint()), projected.grouping());
        assertArrayEquals(json(report), projected.attachment());
        assertTrue(projected.failures().isEmpty());
    }

    @Test void serializesOnlySanitizedFieldsWithoutChangingGlobalCaptureState() {
        var scopes = Sentry.getCurrentScopes();
        var handler = Thread.getDefaultUncaughtExceptionHandler();
        var report = errorReport();
        var projected = SentryDiagnosticTransport.project(report, json(report));
        assertEquals(report.id(), projected.id());
        assertEquals(report.unixMillis(), projected.unixMillis());
        assertEquals("client.error", projected.category());
        assertEquals(List.of("client.error", "PHOTO_READBACK_PROCESS", "{{ default }}"), projected.grouping());
        assertEquals(0L, projected.numbers().integers().get("frame_interval_nanos"));
        assertEquals(TelemetryIncident.Level.ERROR, projected.level());
        assertEquals("NVIDIA", projected.context().get("gpu_vendor"));
        assertEquals(report.fingerprint(), projected.context().get("fingerprint"));
        assertEquals(2, projected.failures().size());
        assertEquals("java.lang.IllegalArgumentException", projected.failures().getFirst().type());
        var frames = projected.failures().getFirst().frames();
        assertEquals("runTick", frames.getFirst().method());
        assertEquals("throwing", frames.get(1).method());
        assertEquals("Photo.java", frames.get(1).fileName());
        String wire = new String(projected.attachment(), StandardCharsets.UTF_8) + projected.context() + projected.failures();
        assertFalse(wire.contains(PRIVATE_MESSAGE));
        assertFalse(wire.contains(PRIVATE_PATH));
        assertFalse(wire.contains("player_name"));
        assertFalse(wire.contains("server_address"));
        assertSame(scopes, Sentry.getCurrentScopes());
        assertSame(handler, Thread.getDefaultUncaughtExceptionHandler());
    }

    @Test void connectionTestContainsNoExceptionOrTimeline() {
        var report = report(DiagnosticReport.Kind.TEST_UPLOAD, null);
        var projected = SentryDiagnosticTransport.project(report, json(report));
        assertEquals(TelemetryIncident.Level.INFO, projected.level());
        assertEquals("client.test_upload", projected.category());
        assertTrue(projected.failures().isEmpty());
        assertFalse(projected.context().containsKey("failure_point"));
        String attachment = new String(projected.attachment(), StandardCharsets.UTF_8);
        assertTrue(attachment.contains("\"application_frames\":[]"));
        assertTrue(attachment.contains("\"work_spans\":[]"));
    }

    @Test void attachmentBytesAreOwnedByTheirEvent() {
        var report = report(DiagnosticReport.Kind.MANUAL, null);
        byte[] bytes = json(report), expected = bytes.clone();
        var projected = SentryDiagnosticTransport.project(report, bytes);
        Arrays.fill(bytes, (byte) 'x');
        assertArrayEquals(expected, projected.attachment());
        Arrays.fill(projected.attachment(), (byte) 'x');
        assertArrayEquals(expected, projected.attachment());
    }

    @Test void invalidAttachmentCannotBeProjected() {
        var report = report(DiagnosticReport.Kind.MANUAL, null);
        assertThrows(IllegalArgumentException.class, () -> SentryDiagnosticTransport.project(report, new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> SentryDiagnosticTransport.project(report, new byte[DiagnosticJson.MAX_BYTES + 1]));
    }

    private static DiagnosticReport errorReport() {
        var cause = new IllegalArgumentException(PRIVATE_MESSAGE);
        cause.setStackTrace(new StackTraceElement[] {
            new StackTraceElement("net.methanium.veiled.client.Photo", "throwing", "/home/" + PRIVATE_PATH + "/Photo.java", 23),
            new StackTraceElement("net.minecraft.client.Minecraft", "runTick", "Minecraft.java", 51)
        });
        var failure = new IllegalStateException(PRIVATE_MESSAGE, cause);
        failure.setStackTrace(new StackTraceElement[] {
            new StackTraceElement("net.methanium.veiled.client.Photo", "capturing", "Photo.java", 70)
        });
        return report(DiagnosticReport.Kind.ERROR, SanitizedFailure.capture(failure));
    }

    private static DiagnosticReport report(DiagnosticReport.Kind kind, SanitizedFailure failure) {
        return new DiagnosticReport(UUID.randomUUID(), UUID.randomUUID(), System.currentTimeMillis(), 0, kind,
            failure == null ? null : DiagnosticFailurePoint.PHOTO_READBACK_PROCESS, failure, 0, 0,
            Map.of("gpu_vendor", "NVIDIA", "build", "synthetic-build", "player_name", PRIVATE_MESSAGE,
                "server_address", PRIVATE_MESSAGE), new ClientFlightRecorder.Snapshot(List.of(), List.of()));
    }

    private static byte[] json(DiagnosticReport report) {
        return DiagnosticJson.encode(report).getBytes(StandardCharsets.UTF_8);
    }
}

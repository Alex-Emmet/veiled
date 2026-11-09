package net.methanium.veiled.client.diagnostics;

import com.sun.net.httpserver.HttpServer;
import io.sentry.ISerializer;
import io.sentry.Sentry;
import io.sentry.SentryEnvelope;
import io.sentry.SentryEnvelopeItem;
import io.sentry.SentryEvent;
import io.sentry.SentryItemType;
import io.sentry.SentryLevel;
import io.sentry.SentryOptions;
import net.methanium.veiled.debug.client.ClientFlightRecorder;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.client.DiagnosticJson;
import net.methanium.veiled.debug.client.DiagnosticReport;
import net.methanium.veiled.debug.client.SanitizedFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Sends synthetic reports only to an in-process loopback HTTP endpoint. */
@Timeout(10)
class SentryDiagnosticTransportTest {
    private static final String PRIVATE_MESSAGE = "private-message-should-not-be-exported";
    private static final String PRIVATE_PATH = "private-source-user";
    private static final ISerializer SERIALIZER = new SentryOptions().getSerializer();
    @Test void anomalyKeepsTypedHistoryInItsOwnAttachment() throws Exception {
        var signal=net.methanium.veiled.debug.client.DiagnosticSignal.UNEXPECTED_SCREEN_REPAIR;
        var mark=new net.methanium.veiled.debug.client.UiMark(10,net.methanium.veiled.debug.client.NavigationReason.RECONCILE,
            net.methanium.veiled.debug.client.DiagnosticWorkload.WORLD,net.methanium.veiled.debug.client.DiagnosticWorkload.ROLE_BOOK,true,false,false);
        var report=new DiagnosticReport(UUID.randomUUID(),UUID.randomUUID(),System.currentTimeMillis(),20,DiagnosticReport.Kind.ANOMALY,
            null,null,0,0,Map.of("workload","ROLE_BOOK"),new ClientFlightRecorder.Snapshot(List.of(),List.of()),signal,List.of(mark));
        try(var server=new IngestServer(false);var transport=new SentryDiagnosticTransport(server.dsn(),"veiled@test","test",() -> true)) {
            transport.send(report,json(report));var items=items(envelope(server.take()));var event=items.getFirst().getEvent(SERIALIZER);
            assertEquals(SentryLevel.WARNING,event.getLevel());
            assertEquals("Veiled private room invariant",event.getMessage().getFormatted());
            assertEquals(signal.name(),event.getTag("veiled.signal"));
            assertEquals(List.of("veiled.client",report.fingerprint()),event.getFingerprints());
            assertArrayEquals(json(report),items.get(1).getData());
            assertNull(event.getExceptions());
        }
    }

    @Test
    void serializesOnlySanitizedFieldsWithoutChangingGlobalCaptureState() throws Exception {
        var scopes = Sentry.getCurrentScopes();
        var handler = Thread.getDefaultUncaughtExceptionHandler();
        DiagnosticReport report = errorReport();
        byte[] json = json(report);
        try (IngestServer server = new IngestServer(false);
             var transport = new SentryDiagnosticTransport(server.dsn(), "veiled@test-build", "test", () -> true)) {
            transport.send(report, json);
            byte[] bytes = server.take();
            var envelope = envelope(bytes);
            var items = items(envelope);
            assertEquals(2, items.size());
            assertEquals(SentryItemType.Event, items.get(0).getHeader().getType());
            assertEquals(SentryItemType.Attachment, items.get(1).getHeader().getType());
            assertEquals("veiled-client-report.json", items.get(1).getHeader().getFileName());
            assertArrayEquals(json, items.get(1).getData());
            assertNull(envelope.getHeader().getSdkVersion());

            SentryEvent event = items.get(0).getEvent(SERIALIZER);
            assertNotNull(event);
            assertEquals(report.id().toString().replace("-", ""), event.getEventId().toString());
            assertEquals("Veiled client error", event.getMessage().getFormatted());
            assertEquals("veiled@test-build", event.getRelease());
            assertEquals("test", event.getEnvironment());
            assertEquals("NVIDIA", event.getTag("veiled.gpu_vendor"));
            assertEquals("synthetic-gpu", event.getTag("veiled.gpu_name"));
            assertEquals("synthetic-driver", event.getTag("veiled.gpu_driver"));
            assertEquals("synthetic-build", event.getTag("veiled.build"));
            assertNull(event.getUser());
            assertNull(event.getServerName());
            assertNull(event.getRequest());
            assertNull(event.getSdk());
            assertNull(event.getThreads());
            assertNull(event.getBreadcrumbs());
            assertTrue(event.getContexts().isEmpty());
            assertEquals(List.of("veiled.client", report.fingerprint()), event.getFingerprints());

            var exceptions = event.getExceptions();
            assertNotNull(exceptions);
            assertEquals(2, exceptions.size());
            assertEquals("IllegalArgumentException", exceptions.get(0).getType());
            assertEquals("IllegalStateException", exceptions.get(1).getType());
            for (var exception : exceptions) assertNull(exception.getValue());
            var frames = exceptions.get(0).getStacktrace().getFrames();
            assertEquals("runTick", frames.get(0).getFunction());
            assertEquals("throwing", frames.get(1).getFunction());
            assertEquals("Photo.java", frames.get(1).getFilename());
            assertEquals(Boolean.FALSE, frames.get(0).isInApp());
            assertEquals(Boolean.TRUE, frames.get(1).isInApp());
            assertNull(frames.get(1).getAbsPath());
            assertNull(frames.get(1).getVars());
            assertNull(frames.get(1).getContextLine());

            String wire = new String(bytes, StandardCharsets.UTF_8);
            assertFalse(wire.contains(PRIVATE_MESSAGE));
            assertFalse(wire.contains(PRIVATE_PATH));
            assertFalse(wire.contains("player_name"));
            assertFalse(wire.contains("server_address"));
            assertFalse(wire.contains("\"modules\":"));
            assertSame(scopes, Sentry.getCurrentScopes());
            assertSame(handler, Thread.getDefaultUncaughtExceptionHandler());
        }
        assertSame(scopes, Sentry.getCurrentScopes());
        assertSame(handler, Thread.getDefaultUncaughtExceptionHandler());
    }

    @Test
    void connectionTestContainsNoExceptionOrTimeline() throws Exception {
        DiagnosticReport report = new DiagnosticReport(UUID.randomUUID(), UUID.randomUUID(),
            System.currentTimeMillis(), 0, DiagnosticReport.Kind.TEST_UPLOAD, null, null, 0, 0,
            Map.of("build", "synthetic-build", "gpu_vendor", "NVIDIA"),
            new ClientFlightRecorder.Snapshot(List.of(), List.of()));
        byte[] json = json(report);
        try (IngestServer server = new IngestServer(false);
             var transport = new SentryDiagnosticTransport(server.dsn(), "veiled@test-build", "test", () -> true)) {
            transport.send(report, json);
            var items = items(envelope(server.take()));
            assertEquals(2, items.size());
            SentryEvent event = items.get(0).getEvent(SERIALIZER);
            assertNotNull(event);
            assertEquals(SentryLevel.INFO, event.getLevel());
            assertEquals("Veiled diagnostics connection test", event.getMessage().getFormatted());
            assertEquals("test_upload", event.getTag("veiled.kind"));
            assertEquals(List.of("veiled.client", "veiled.client.test_upload"), event.getFingerprints());
            assertNull(event.getExceptions());
            assertNull(event.getThreads());
            assertNull(event.getTag("veiled.failure_point"));
            assertArrayEquals(json, items.get(1).getData());
            String attachment = new String(items.get(1).getData(), StandardCharsets.UTF_8);
            assertTrue(attachment.contains("\"failure\":null"));
            assertTrue(attachment.contains("\"application_frames\":[]"));
            assertTrue(attachment.contains("\"work_spans\":[]"));
            assertFalse(attachment.contains("wall_duration_nanos"));
            assertFalse(attachment.contains("start_offset_nanos"));
        }
    }

    @Test
    void revocationDropsAnAlreadyQueuedEvent() throws Exception {
        AtomicBoolean permission = new AtomicBoolean(true);
        try (IngestServer server = new IngestServer(true);
             var transport = new SentryDiagnosticTransport(server.dsn(), "test", "test", permission::get)) {
            DiagnosticReport first = manualReport();
            transport.send(first, json(first));
            assertNotNull(server.take()); // The sender is blocked waiting for this HTTP response.
            DiagnosticReport queued = manualReport();
            transport.send(queued, json(queued));
            permission.set(false);
            server.releaseFirst();
            transport.close();
            assertEquals(1, server.requestCount());
            assertNull(server.poll());
        }
    }

    @Test
    void aRevokedInstanceCannotResumeAfterReenabling() throws Exception {
        AtomicBoolean permission = new AtomicBoolean(true);
        try (IngestServer server = new IngestServer(false);
             var transport = new SentryDiagnosticTransport(server.dsn(), "test", "test", permission::get)) {
            DiagnosticReport report = manualReport();
            permission.set(false);
            transport.send(report, json(report));
            permission.set(true);
            transport.send(report, json(report));
            transport.close();
            assertEquals(0, server.requestCount());
        }
    }

    @Test
    void attachmentBytesAreOwnedByTheirEvent() throws Exception {
        try (IngestServer server = new IngestServer(true);
             var transport = new SentryDiagnosticTransport(server.dsn(), "test", "test", () -> true)) {
            DiagnosticReport first = manualReport();
            transport.send(first, json(first));
            server.take();
            DiagnosticReport second = manualReport();
            byte[] bytes = json(second);
            byte[] expected = bytes.clone();
            transport.send(second, bytes);
            Arrays.fill(bytes, (byte) 'x');
            server.releaseFirst();
            var envelope = envelope(server.take());
            var items = items(envelope);
            assertEquals(2, items.size());
            assertArrayEquals(expected, items.get(1).getData());
            assertEquals(second.id().toString().replace("-", ""), envelope.getHeader().getEventId().toString());
        }
    }

    @Test
    void missingPermissionOrInvalidAttachmentCannotSend() throws Exception {
        try (IngestServer server = new IngestServer(false)) {
            assertThrows(IllegalStateException.class, () ->
                new SentryDiagnosticTransport(server.dsn(), "test", "test", () -> false));
            try (var transport = new SentryDiagnosticTransport(server.dsn(), "test", "test", () -> true)) {
                assertThrows(IllegalArgumentException.class, () -> transport.send(manualReport(), new byte[0]));
                assertThrows(IllegalArgumentException.class, () ->
                    transport.send(manualReport(), new byte[DiagnosticJson.MAX_BYTES + 1]));
            }
            assertEquals(0, server.requestCount());
        }
    }

    private static DiagnosticReport errorReport() {
        var cause = new IllegalArgumentException(PRIVATE_MESSAGE);
        cause.setStackTrace(new StackTraceElement[] {
            new StackTraceElement("net.methanium.veiled.client.Photo", "throwing",
                "/home/" + PRIVATE_PATH + "/Photo.java", 23),
            new StackTraceElement("net.minecraft.client.Minecraft", "runTick", "Minecraft.java", 51)
        });
        var failure = new IllegalStateException(PRIVATE_MESSAGE, cause);
        failure.setStackTrace(new StackTraceElement[] {
            new StackTraceElement("net.methanium.veiled.client.Photo", "capturing", "Photo.java", 70)
        });
        return report(DiagnosticReport.Kind.ERROR, SanitizedFailure.capture(failure));
    }

    private static DiagnosticReport manualReport() {
        return report(DiagnosticReport.Kind.MANUAL, null);
    }

    private static DiagnosticReport report(DiagnosticReport.Kind kind, SanitizedFailure failure) {
        return new DiagnosticReport(UUID.randomUUID(), UUID.randomUUID(), System.currentTimeMillis(), 0,
            kind, failure == null ? null : DiagnosticFailurePoint.PHOTO_READBACK_PROCESS, failure,
            0, 0, Map.of("gpu_vendor", "NVIDIA", "gpu_name", "synthetic-gpu",
                "gpu_driver", "synthetic-driver", "build", "synthetic-build", "sprinting", "true",
                "player_name", PRIVATE_MESSAGE, "server_address", PRIVATE_MESSAGE),
            new ClientFlightRecorder.Snapshot(List.of(), List.of()));
    }

    private static byte[] json(DiagnosticReport report) {
        return DiagnosticJson.encode(report).getBytes(StandardCharsets.UTF_8);
    }

    private static SentryEnvelope envelope(byte[] bytes) {
        SentryEnvelope envelope = SERIALIZER.deserializeEnvelope(new ByteArrayInputStream(bytes));
        assertNotNull(envelope);
        return envelope;
    }

    private static List<SentryEnvelopeItem> items(SentryEnvelope envelope) {
        var items = new ArrayList<SentryEnvelopeItem>();
        envelope.getItems().forEach(items::add);
        return items;
    }

    private static final class IngestServer implements AutoCloseable {
        private final HttpServer server;
        private final BlockingQueue<byte[]> requests = new LinkedBlockingQueue<>();
        private final AtomicInteger requestCount = new AtomicInteger();
        private final AtomicBoolean holdFirst;
        private final CountDownLatch release = new CountDownLatch(1);

        private IngestServer(boolean holdFirst) throws IOException {
            this.holdFirst = new AtomicBoolean(holdFirst);
            server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            server.createContext("/api/42/envelope/", exchange -> {
                try (exchange) {
                    InputStream raw = exchange.getRequestBody();
                    try (InputStream input = "gzip".equals(exchange.getRequestHeaders().getFirst("Content-Encoding"))
                            ? new GZIPInputStream(raw) : raw) {
                        byte[] bytes = input.readAllBytes();
                        requestCount.incrementAndGet();
                        requests.add(bytes);
                    }
                    if (this.holdFirst.compareAndSet(true, false)) {
                        try {
                            if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("Test response was not released");
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IOException("Test server interrupted");
                        }
                    }
                    byte[] response = "{}".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, response.length);
                    exchange.getResponseBody().write(response);
                }
            });
            server.start();
        }

        private String dsn() {
            return "http://public@127.0.0.1:" + server.getAddress().getPort() + "/42";
        }

        private byte[] take() throws InterruptedException {
            byte[] bytes = requests.poll(5, TimeUnit.SECONDS);
            assertNotNull(bytes, "The synthetic event did not reach the loopback endpoint");
            return bytes;
        }

        private byte[] poll() { return requests.poll(); }
        private int requestCount() { return requestCount.get(); }
        private void releaseFirst() { release.countDown(); }

        @Override
        public void close() {
            releaseFirst();
            server.stop(0);
        }
    }
}

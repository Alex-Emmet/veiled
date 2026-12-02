package net.methanium.veiled.telemetry;

import com.sun.net.httpserver.HttpServer;
import io.sentry.*;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DurableTransportTest {
    @TempDir Path directory;

    @Test void localOnlyRetentionUsesInjectedClockAndBoundedPasses() throws Exception {
        var now = new java.util.concurrent.atomic.AtomicLong(1000);
        var options = new SentryOptions();
        var policy = new TelemetryPolicy("", "veiled@test", "development", false, TelemetryLimits.defaults());
        try (var transport = new DurableTransport(options, new RequestDetails("http://localhost/", Map.of()),
                directory, policy, now::get, System::nanoTime, new DurableTransport.MaintenanceBudget(2, 1, 100_000_000))) {
            for (int i = 0; i < 4; i++) transport.send(SentryEnvelope.from(options.getSerializer(), new SentryEvent(), null), new Hint());
            assertEquals(4, transport.status(0, 0, "", "").pendingItems());
            now.set(500);
            transport.retryOne();
            assertEquals(4, transport.status(0, 0, "", "").pendingItems());
            now.set(1001 + policy.limits().retentionMillis());
            transport.retryOne();
            assertTrue(transport.status(0, 0, "", "").pendingItems() >= 3);
            for (int i = 0; i < 20; i++) transport.retryOne();
            var status = transport.status(0, 0, "", "");
            assertEquals(0, status.pendingItems());
            assertEquals(4, status.lost());
            assertEquals(0, status.attempted());
            assertEquals(0, status.accepted());
        }
    }

    @Test void persistedLogLimitsDoNotStopErrorEnvelopesAfterRestart() throws Exception {
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                requests.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().add("X-Sentry-Rate-Limits", "60:log_item:organization,60:future_category:organization");
                exchange.sendResponseHeaders(200, -1);
            } finally { exchange.close(); }
        });
        server.start();
        var options = new SentryOptions();
        var request = new RequestDetails("http://127.0.0.1:" + server.getAddress().getPort() + "/", Map.of());
        var policy = new TelemetryPolicy("https://public@example.invalid/1", "veiled@test", "development", false, TelemetryLimits.defaults());
        try {
            try (var transport = new DurableTransport(options, request, directory, policy)) {
                transport.send(SentryEnvelope.from(options.getSerializer(), new SentryEvent(), null), new Hint());
                transport.flush(3000);
                var log = options.getSerializer().deserializeEnvelope(new java.io.ByteArrayInputStream(
                    "{}\n{\"type\":\"log\",\"length\":2}\n{}".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                transport.send(log, new Hint());
                transport.send(SentryEnvelope.from(options.getSerializer(), new SentryEvent(), null), new Hint());
                transport.flush(3000);
                assertEquals(2, requests.get());
                assertEquals(1, transport.status(0, 0, "", "").pendingItems());
            }
            try (var restarted = new DurableTransport(options, request, directory, policy)) {
                restarted.send(SentryEnvelope.from(options.getSerializer(), new SentryEvent(), null), new Hint());
                restarted.flush(3000);
                assertEquals(3, requests.get());
                assertEquals(1, restarted.status(0, 0, "", "").pendingItems());
            }
        } finally { server.stop(0); }
    }

    @Test void blockedHttpDoesNotOwnTheStorageMonitorAndFlushDrainsTheBurst() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                if (requests.incrementAndGet() == 1) {
                    started.countDown();
                    if (!release.await(5, TimeUnit.SECONDS)) throw new java.io.IOException("Fixture was not released");
                }
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(200, -1);
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); }
        });
        server.start();
        var options = new SentryOptions();
        var policy = new TelemetryPolicy("https://public@example.invalid/1", "veiled@test", "development", false, TelemetryLimits.defaults());
        try (var transport = new DurableTransport(options,
                new RequestDetails("http://127.0.0.1:" + server.getAddress().getPort() + "/", Map.of()), directory, policy)) {
            var envelope = SentryEnvelope.from(options.getSerializer(), new SentryEvent(), null);
            transport.send(envelope, new Hint());
            transport.retryOne();
            assertTrue(started.await(2, TimeUnit.SECONDS));
            try (var submission = java.util.concurrent.Executors.newSingleThreadExecutor()) {
                submission.submit(() -> transport.send(envelope, new Hint())).get(1, TimeUnit.SECONDS);
                assertEquals(2, transport.status(0, 0, "", "").persisted());
                release.countDown();
                transport.flush(3000);
                assertEquals(2, transport.status(0, 0, "", "").accepted());
                assertEquals(0, transport.status(0, 0, "", "").pendingItems());
            }
        } finally { release.countDown(); server.stop(0); }
    }
}

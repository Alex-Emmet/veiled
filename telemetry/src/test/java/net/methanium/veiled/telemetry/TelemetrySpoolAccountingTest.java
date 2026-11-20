package net.methanium.veiled.telemetry;

import io.sentry.Hint;
import io.sentry.RequestDetails;
import io.sentry.SentryEnvelope;
import io.sentry.SentryEvent;
import io.sentry.SentryOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class TelemetrySpoolAccountingTest {
    @TempDir Path root;

    @Test void accountsForUnknownFilesAndReclaimsTemporaryBytesInBoundedSteps() throws Exception {
        Path spool = Files.createDirectory(root.resolve("e3b0c44298fc1c149afbf4c8"));
        Files.write(spool.resolve("pending-123.tmp"), new byte[80]);
        Files.write(spool.resolve("state.quarantine"), new byte[20]);
        Files.write(spool.resolve("unfamiliar.data"), new byte[40]);
        Files.write(spool.resolve("future.env"), new byte[30]);
        var options = new SentryOptions();
        var policy = localPolicy();
        try (var transport = new DurableTransport(options, new RequestDetails("http://localhost/", Map.of()),
                root, policy, () -> 1000, () -> 0, new DurableTransport.MaintenanceBudget(1, 1, 1))) {
            assertTrue(status(transport).pendingBytes() < 170);
            for (int i = 0; i < 16; i++) transport.retryOne();
            assertEquals(90, status(transport).pendingBytes());
            assertEquals(1, status(transport).pendingItems());
            assertEquals("DEGRADED_SPOOL_CONTENTS", status(transport).storageState());
            assertFalse(Files.exists(spool.resolve("pending-123.tmp")));
            assertTrue(Files.exists(spool.resolve("future.env")));
            assertTrue(Files.exists(spool.resolve("unfamiliar.data")));
            assertTrue(Files.exists(spool.resolve("state.quarantine")));
        }
    }

    @Test void failedPromotionProtectsTheVolatileCopyUntilTheDirectoryBarrierSucceeds() throws Exception {
        var time = new AtomicLong();
        var clock = new AtomicLong(1000);
        var options = new SentryOptions();
        var request = new RequestDetails("http://localhost/", Map.of());
        var policy = localPolicy();
        DurableTransport contender;
        try (var owner = new DurableTransport(options, request, root, policy)) {
            contender = new DurableTransport(options, request, root, policy, clock::get, time::get,
                new DurableTransport.MaintenanceBudget(32, 8, 1_000_000));
            contender.send(SentryEnvelope.from(options.getSerializer(), new SentryEvent(), null), new Hint());
            assertEquals(1, status(contender).memoryPendingItems());
        }
        try (contender) {
            var forces = new AtomicInteger();
            contender.storageFaults(new DurableTransport.StorageFaults() {
                @Override public void directoryForce() throws IOException {
                    if (forces.incrementAndGet() > 1) throw new IOException("Injected directory force failure");
                }
            });
            time.set(TimeUnit.SECONDS.toNanos(6));
            contender.retryOne();
            var pending = status(contender);
            assertEquals(1, pending.pendingItems());
            assertEquals(1, pending.memoryPendingItems());
            assertEquals(0, pending.persisted());
            assertEquals(0, pending.lost());
            assertEquals("DIRECTORY_FORCE_FAILED", pending.lastFailure());

            clock.set(1001 + policy.limits().retentionMillis());
            contender.retryOne();
            assertEquals(1, status(contender).memoryPendingItems());
            assertEquals(0, status(contender).lost());

            clock.set(1000);
            contender.storageFaults(new DurableTransport.StorageFaults() {});
            contender.retryOne();
            var recovered = status(contender);
            assertEquals(1, recovered.pendingItems());
            assertEquals(0, recovered.memoryPendingItems());
            assertEquals(1, recovered.persisted());
            assertEquals(0, recovered.attempted());
            assertEquals(0, recovered.lost());
        }
    }

    private static TelemetryPolicy localPolicy() {
        return new TelemetryPolicy("", "veiled@test", "development", false, TelemetryLimits.defaults());
    }

    private static TelemetryStatus status(DurableTransport transport) {
        return transport.status(0, 0, "", "");
    }
}

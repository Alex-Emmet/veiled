package net.methanium.veiled.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class CatalogueOnlineRetentionTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    @TempDir Path root;
    private CatalogueStore store;

    @BeforeEach void catalogue() { store = new CatalogueStore(root); }

    @Test void externalSharedOwnerAndLocalReferencesExcludeCollection() throws Exception {
        String retired = publish("retired");
        String current = publish("current");
        Path lock = Files.createFile(store.generationLock(retired));
        CatalogueRetentionTest.withExternalLock(lock, "hold-shared", () -> {
            try (var first = store.leaseGeneration(retired); var second = store.leaseGeneration(retired)) {
                assertEquals(List.of(retired), online(false).leased());
                first.close();
                assertEquals(List.of(retired), online(true).leased());
            }
            assertEquals(List.of(retired), online(true).leased());
        });
        assertEquals(List.of(retired), online(true).removed());
        assertTrue(Files.exists(store.generationFile(current)));
        assertTrue(Files.exists(lock));
    }

    @Test void onlineCliSkipsTheServedGenerationAndRetainsRollback() throws Exception {
        String retired = publish("retired");
        String rollback = publish("rollback");
        String serving = publish("serving");
        var config = new RelayConfiguration("127.0.0.1", 8080, root, 1, 1, 25570, 25571, 25572, 4, 8);
        try (var server = new CatalogueServer(config, CatalogueObservations.NONE, 0, 0, ignored -> { })) {
            assertTrue(server.ready());
            String current = publish("current");
            var probe = CatalogueRetentionTest.startLockProbe(store.generationLock(serving), "probe");
            try {
                assertTrue(probe.waitFor(5, TimeUnit.SECONDS));
                assertEquals(2, probe.exitValue());
            } finally {
                if (probe.isAlive()) probe.destroyForcibly();
            }
            String file = CatalogueRetentionTest.configurationFile(root).toString();
            RelayMain.main(new String[] {"catalogue", "retention", "--config", file, "--online", "--retain", rollback});
            assertTrue(Files.exists(store.generationFile(retired)));
            RelayMain.main(new String[] {"catalogue", "retention", "--config", file, "--online", "--retain", rollback, "--apply"});
            assertFalse(Files.exists(store.generationFile(retired)));
            for (String id : List.of(rollback, serving, current)) assertTrue(Files.exists(store.generationFile(id)));
        }
    }

    @Test void candidateThatBecomesInactiveDuringValidationRemainsReadableAndIsNeverInstalled() throws Exception {
        String current = publish("current");
        try (var active = new CatalogueActiveGeneration(); var worker = Executors.newSingleThreadExecutor()) {
            assertTrue(active.reload(store, store::snapshot));
            String candidate = publish("candidate");
            var validating = new CountDownLatch(1);
            var release = new CompletableFuture<Void>();
            var result = worker.submit(() -> active.reload(store, identity -> {
                assertEquals(candidate, identity);
                validating.countDown();
                release.join();
                return store.snapshot(identity);
            }));
            try {
                assertTrue(validating.await(5, TimeUnit.SECONDS));
                CatalogueRetentionTest.activate(root, current);
                assertEquals(List.of(candidate), online(true).leased());
            } finally {
                release.complete(null);
            }
            assertFalse(result.get(5, TimeUnit.SECONDS));
            assertEquals(current, active.identity());
            assertEquals(List.of(candidate), online(true).removed());
        }
    }

    @Test void racingAdmissionRetainsTheSnapshotItObtainsAcrossTheSwap() throws Exception {
        String old = publish("previous");
        try (var active = new CatalogueActiveGeneration()) {
            assertTrue(active.reload(store, store::snapshot));
            String next = publish("replacement");
            var start = new CyclicBarrier(2);
            var admitted = CompletableFuture.supplyAsync(() -> {
                await(start);
                return active.retain();
            });
            await(start);
            assertTrue(active.reload(store, store::snapshot));
            try (var reader = admitted.get(5, TimeUnit.SECONDS)) {
                var previous = reader.snapshot().release("previous", 3);
                if (previous != null) {
                    assertEquals(List.of(old), online(true).leased());
                } else {
                    assertEquals(List.of(old), online(true).removed());
                    assertNotNull(reader.snapshot().release("replacement", 3));
                }
                assertEquals(next, active.identity());
            }
        }
    }

    @Test void finalAdmissionDefersWhilePublisherOwnsThePointer() throws Exception {
        String old = publish("last-valid");
        try (var active = new CatalogueActiveGeneration()) {
            assertTrue(active.reload(store, store::snapshot));
            String next = publish("candidate");
            var validating = new AtomicReference<CatalogueFileLock>();
            try {
                assertFalse(active.reload(store, identity -> {
                    var snapshot = store.snapshot(identity);
                    validating.set(store.publisherLock(false));
                    return snapshot;
                }));
                assertEquals(old, active.identity());
                try (var lease = CatalogueGenerationLease.collect(store.generationLock(next))) {
                    assertNotNull(lease);
                }
            } finally {
                var publisher = validating.get();
                if (publisher != null) publisher.close();
            }
            assertTrue(active.reload(store, store::snapshot));
            assertEquals(next, active.identity());
        }
    }

    @Test void queuedRequestReadsItsOldGenerationAfterReload() throws Exception {
        String old = publish("previous");
        try (var client = HttpClient.newHttpClient(); var server = new ServerFixture()) {
            var pending = request(client, server, "previous");
            server.awaitQueued();
            publish("replacement");
            server.reload();
            assertEquals(List.of(old), online(true).leased());
            server.release();
            var response = pending.get(5, TimeUnit.SECONDS);
            assertEquals(200, response.statusCode());
            assertTrue(response.body().contains("previous"));
            assertEquals(404, request(client, server, "previous").get(5, TimeUnit.SECONDS).statusCode());
            assertEquals(List.of(old), online(true).removed());
        }
    }

    @Test void rejectionAndShutdownDiscardRetireTheirGenerationReferences() throws Exception {
        String queuedGeneration = publish("queued");
        try (var client = HttpClient.newHttpClient(); var server = new ServerFixture()) {
            var pending = request(client, server, "queued");
            server.awaitQueued();
            String rejected = publish("rejected");
            server.reload();
            assertEquals(503, request(client, server, "rejected").get(5, TimeUnit.SECONDS).statusCode());
            publish("current");
            server.reload();
            var first = online(true);
            assertEquals(List.of(rejected), first.removed());
            assertEquals(List.of(queuedGeneration), first.leased());

            server.server.close();
            assertEquals(List.of(queuedGeneration), online(true).removed());
            assertThrows(IOException.class, () -> store.collectRetiredGenerations(Set.of(), true));
            pending.cancel(true);
        }
    }

    private CatalogueRetention.Report online(boolean apply) throws IOException {
        var report = store.collectRetiredGenerations(Set.of(), apply, true);
        assertNull(report.failure());
        return report;
    }

    private String publish(String marker) throws Exception {
        Path staging = root.resolve("test-" + marker);
        try (var db = CatalogueDatabase.open(staging, false, false)) {
            CatalogueDatabase.create(db);
            var release = CataloguePublicationTest.release(marker, marker, 2);
            CatalogueDatabase.addRelease(db, release, CatalogueIndexEncoding.release(release));
        }
        Path file = staging.resolveSibling(staging.getFileName() + ".mv.db");
        return CatalogueRetentionTest.publishDatabase(store, file);
    }

    private static CompletableFuture<HttpResponse<String>> request(HttpClient client, ServerFixture server, String id) {
        var uri = URI.create("http://127.0.0.1:" + server.server.localAddress().getPort() + "/v3/map-releases/" + id);
        var request = HttpRequest.newBuilder(uri).timeout(TIMEOUT).build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void await(CyclicBarrier barrier) {
        try { barrier.await(5, TimeUnit.SECONDS); }
        catch (Exception failure) { throw new AssertionError(failure); }
    }

    private final class ServerFixture implements AutoCloseable {
        private final AtomicReference<Runnable> reload = new AtomicReference<>();
        private final CompletableFuture<Void> releaseWorker = new CompletableFuture<>();
        final CatalogueServer server;
        private final ThreadPoolExecutor content;

        ServerFixture() throws Exception {
            var config = new RelayConfiguration("127.0.0.1", 8080, root, 1, 1, 25570, 25571, 25572, 4, 8);
            server = new CatalogueServer(config, CatalogueObservations.NONE, 0, 0, reload::set);
            try {
                var field = CatalogueServer.class.getDeclaredField("content");
                field.setAccessible(true);
                content = (ThreadPoolExecutor) field.get(server);
                var occupied = new CountDownLatch(1);
                content.execute(() -> {
                    occupied.countDown();
                    releaseWorker.join();
                });
                assertTrue(occupied.await(5, TimeUnit.SECONDS));
            } catch (Exception | Error failure) {
                release();
                server.close();
                throw failure;
            }
        }

        void reload() { reload.get().run(); }
        void release() { releaseWorker.complete(null); }

        void awaitQueued() {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                while (content.getQueue().isEmpty()) Thread.sleep(10);
            });
        }

        @Override public void close() throws InterruptedException {
            release();
            server.close();
            server.awaitLocalStop();
        }
    }
}

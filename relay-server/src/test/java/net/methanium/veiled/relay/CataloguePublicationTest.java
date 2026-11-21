package net.methanium.veiled.relay;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.CatalogueIndexLimits;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CataloguePublicationTest {
    @TempDir Path root;

    @Test void candidatesUseReaderCountByteAndIdentityBounds() throws Exception {
        var sample = release("legacy", "", 1);
        assertThrows(IOException.class, () -> CatalogueIndexEncoding.releases(List.of(sample, sample)));
        assertThrows(IOException.class, () -> CatalogueIndexEncoding.releases(
            Collections.nCopies(CatalogueIndexLimits.RELEASE_COUNT + 1, sample)));

        var family = new MapFamily(new MapFamilyKey(UUID.randomUUID(), "operator", "map"), "Map",
            List.of(new IndexedMapRelease(sample, "Release 1", 1, true, 100)));
        assertThrows(IOException.class, () -> CatalogueIndexEncoding.families(List.of(family, family)));
        assertThrows(IOException.class, () -> CatalogueIndexEncoding.families(
            Collections.nCopies(CatalogueIndexLimits.FAMILY_COUNT + 1, family)));

        String description = "界".repeat(4096);
        var excessive = IntStream.range(0, CatalogueIndexLimits.INDEX_BYTES / 12_288 + 1)
            .mapToObj(i -> release("release-" + i, description, 1)).toList();
        assertThrows(IOException.class, () -> CatalogueIndexEncoding.releases(excessive));
    }

    @Test void firstImportKeepsLegacyMembershipAndFailedCandidateKeepsPublishedMetadata() throws Exception {
        var legacy = release("legacy", "", 1);
        var releases = Files.createDirectories(root.resolve("releases"));
        Files.write(releases.resolve("legacy.json"), CatalogueIndexEncoding.release(legacy));
        Path input = Files.createDirectory(root.resolve("first"));
        var selected = packageFixture(input, "first", "");
        var store = new CatalogueStore(root);
        store.importRelease(input);
        String active = store.activationId();
        assertNotNull(active);
        var snapshot = store.snapshot(active);
        var listing = net.methanium.veiled.hosting.catalogue.json.MapReleaseIndexJson.decode(
            StrictJson.parseDocument(snapshot.releaseBytes()));
        assertEquals(List.of(selected, legacy), listing);
        assertEquals(selected, store.families().getFirst().releases().getFirst().release());

        Path extra = Files.createDirectory(root.resolve("extra"));
        packageFixture(extra, "extra", "");
        byte[] previous = Files.readAllBytes(root.resolve("families.json"));
        assertThrows(IOException.class, () -> store.importRelease(extra));
        assertEquals(active, store.activationId());
        assertArrayEquals(previous, Files.readAllBytes(root.resolve("families.json")));
        assertFalse(Files.exists(releases.resolve("extra.json")));
    }

    @Test void activeGenerationOwnsListingsAndFailedReloadKeepsLastValidatedIndex() throws Exception {
        var legacy = release("legacy", "", 1);
        var modern = release("modern", "", 2);
        var unlisted = release("unlisted", "", 2);
        var family = new MapFamily(new MapFamilyKey(UUID.randomUUID(), "operator", "map"), "Map",
            List.of(new IndexedMapRelease(modern, "Release 1", 1, true, 100)));
        var snapshot = new CatalogueSnapshot(List.of(family), List.of(legacy, modern));
        Files.createDirectories(root.resolve("releases"));
        for (var release : List.of(legacy, modern, unlisted)) {
            Files.write(root.resolve("releases").resolve(release.releaseId() + ".json"), CatalogueIndexEncoding.release(release));
        }
        String id = publishFixture(snapshot);
        var config = configuration();
        try (var server = new CatalogueServer(config); var client = HttpClient.newHttpClient()) {
            assertTrue(server.ready());
            var all = get(client, config.port(), "/v2/maps", null);
            assertEquals(200, all.statusCode());
            assertTrue(all.body().contains("\"legacy\""));
            assertTrue(all.body().contains("\"modern\""));
            assertFalse(all.body().contains("\"unlisted\""));
            assertFalse(get(client, config.port(), "/v1/maps", null).body().contains("\"modern\""));
            assertTrue(get(client, config.port(), "/v3/map-families", null).body().contains("\"modern\""));
            assertEquals(304, get(client, config.port(), "/v2/maps", all.headers().firstValue("ETag").orElseThrow()).statusCode());
            assertEquals(400, get(client, config.port(), "/v2/maps?compatibility=invalid", null).statusCode());

            String compatibility = java.net.URLEncoder.encode(StrictJson.GSON.toJson(modern.compatibility()), StandardCharsets.UTF_8);
            assertEquals(all.body(), get(client, config.port(), "/v2/maps?compatibility=" + compatibility, null).body());
            Files.writeString(root.resolve("active-generation"), "f".repeat(64) + "\n");
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            HttpResponse<String> ready;
            do {
                ready = get(client, config.managementPort(), "/ready", null);
                if (ready.body().contains("\"catalogueReloadFailed\":true")) break;
                Thread.sleep(20);
            } while (System.nanoTime() < deadline);
            assertEquals(200, ready.statusCode());
            assertTrue(ready.body().contains("\"catalogueReloadFailed\":true"));
            assertTrue(ready.body().contains(id));
            assertEquals(all.body(), get(client, config.port(), "/v2/maps", null).body());
        }
    }

    @Test void managementAdmissionIsIndependentOfDownloadSocketsAndQueue() throws Exception {
        var config = configuration();
        var workersStarted = new CountDownLatch(1);
        var releaseWorkers = new CountDownLatch(1);
        try (var server = new CatalogueServer(config);
                var first = new Socket("127.0.0.1", config.port());
                var second = new Socket("127.0.0.1", config.port());
                var client = HttpClient.newHttpClient()) {
            var content = CatalogueServer.class.getDeclaredField("content");
            content.setAccessible(true);
            var executor = (ThreadPoolExecutor) content.get(server);
            executor.execute(() -> {
                workersStarted.countDown();
                try { releaseWorkers.await(); }
                catch (InterruptedException stop) { Thread.currentThread().interrupt(); }
            });
            assertTrue(workersStarted.await(2, TimeUnit.SECONDS));
            executor.execute(() -> {});
            assertEquals(0, executor.getQueue().remainingCapacity());
            try (var overflow = new Socket("127.0.0.1", config.port())) {
                overflow.setSoTimeout(2_000);
                assertEquals(-1, overflow.getInputStream().read());
            }
            assertEquals(200, get(client, config.managementPort(), "/ready", null).statusCode());
            assertEquals(404, get(client, config.managementPort(), "/v2/maps", null).statusCode());
        } finally {
            releaseWorkers.countDown();
        }
    }

    private MapRelease packageFixture(Path directory, String identity, String description) throws IOException {
        var contents = new java.util.TreeMap<String, byte[]>();
        var revision = "bWFw/revisions/1";
        contents.put("payload/maps/map/map.json", "{}".getBytes(StandardCharsets.UTF_8));
        for (String kind : List.of("templates", "match-templates")) {
            String prefix = "payload/worlds/" + kind + "/" + revision + "/";
            contents.put(prefix + "stem", "minecraft:overworld".getBytes(StandardCharsets.UTF_8));
            contents.put(prefix + "manifest.json", "{}".getBytes(StandardCharsets.UTF_8));
            contents.put(prefix + "dimension/region/r.0.0.mca", new byte[]{1});
        }
        contents.put("payload/worlds/acoustics/" + revision + ".bin", new byte[]{2});
        contents.put("payload/worlds/navigation/" + revision + ".bin", new byte[]{3});
        var inventory = contents.entrySet().stream().map(entry -> new net.methanium.veiled.hosting.catalogue.archive.PackageFile(
            entry.getKey(), entry.getValue().length, PackageHashes.sha256(entry.getValue()))).toList();
        var compatibility = release(identity, description, 1).compatibility();
        var manifest = new net.methanium.veiled.hosting.catalogue.archive.PackageManifest(
            net.methanium.veiled.hosting.catalogue.archive.PackageManifest.FORMAT, "map", 1, 1, "map", "payload/maps/map/map.json",
            net.methanium.veiled.hosting.catalogue.archive.PackageManifest.READINESS, compatibility, inventory, null);
        contents.put("package.json", StrictJson.GSON.toJson(manifest).getBytes(StandardCharsets.UTF_8));
        Path archive = directory.resolve("package.zip");
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(archive))) {
            for (var entry : contents.entrySet()) {
                var file = new java.util.zip.ZipEntry(entry.getKey());
                file.setTime(0);
                zip.putNextEntry(file);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }

        var selected = new MapRelease(identity, "Map", description, 4,
            new InstalledMapSelection(PackageHashes.sha256(archive), "map", 1, "map", 1), Files.size(archive), compatibility, null);
        Files.write(directory.resolve("release.json"), CatalogueIndexEncoding.release(selected));
        return selected;
    }

    private String publishFixture(CatalogueSnapshot snapshot) throws IOException {
        var directory = Files.createDirectories(root.resolve("generations"));
        byte[] families = snapshot.familyBytes(), releases = snapshot.releaseBytes();
        var generation = new CatalogueGeneration(PackageHashes.sha256(families), PackageHashes.sha256(releases));
        Files.write(directory.resolve(generation.families() + ".index"), families);
        Files.write(directory.resolve(generation.releases() + ".index"), releases);
        byte[] manifest = generation.encode().getBytes(StandardCharsets.US_ASCII);
        String identity = PackageHashes.sha256(manifest);
        Files.write(directory.resolve(identity + ".manifest"), manifest);
        Files.writeString(root.resolve("active-generation"), identity + "\n");
        return identity;
    }

    private RelayConfiguration configuration() throws IOException {
        return new RelayConfiguration("127.0.0.1", port(), root, 1, 1, port(), port(), port(), 4, 8,
            RelayTransportPolicy.load(new Properties()), false, "127.0.0.1", port());
    }

    private static MapRelease release(String id, String description, int version) {
        var compatibility = new MapCompatibility("26.3", 1, 1, 1, "movement", "build", "registry", List.of("minecraft:overworld"));
        return new MapRelease(id, "Map", description, 4,
            new InstalledMapSelection("0".repeat(64), "map", 1, "world", 1), 100, compatibility, null, null, version);
    }

    private static int port() throws IOException {
        try (var socket = new ServerSocket(0)) { return socket.getLocalPort(); }
    }

    private static HttpResponse<String> get(HttpClient client, int port, String path, String etag) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(2));
        if (etag != null) request.header("If-None-Match", etag);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}

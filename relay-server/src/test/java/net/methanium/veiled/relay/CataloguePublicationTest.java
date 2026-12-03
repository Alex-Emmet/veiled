package net.methanium.veiled.relay;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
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
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.CartographyPreviewPages;
import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.archive.PackagePreview;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.json.CatalogueIndexLimits;
import net.methanium.veiled.hosting.catalogue.json.MapVersionPageJson;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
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

    @Test void pagedPreviewHTTPBindsBlocksToTheReleasedRootAndRejectsChangedBytes() throws Exception {
        Path source = Files.createDirectory(root.resolve("paged"));
        byte[] contents = new byte[3 * CartographyPreviewPages.BLOCK_BYTES + 9];
        new java.util.Random(71).nextBytes(contents);
        java.nio.ByteBuffer.wrap(contents).putInt(CartographyArchiveRef.MAGIC).putInt(CartographyArchiveRef.LEGACY_FORMAT);
        var release = streamedFixture(source, contents, false);
        var store = new CatalogueStore(root);
        Path damaged = Files.createDirectory(root.resolve("damaged-preview"));
        streamedFixture(damaged, contents, true);
        assertEquals("Cartography preview page proof differs from its root",
            assertThrows(IOException.class, () -> store.importRelease(damaged)).getMessage());
        store.importRelease(source);
        var config = configuration();
        try (var server = new CatalogueServer(config, CatalogueObservations.NONE, 0, 0, null); var client = HttpClient.newHttpClient()) {
            String identity = release.preview().sha256();
            byte[] raw = getBytes(client, server.localAddress().getPort(), "/v1/map-previews/" + identity).body();
            assertEquals(identity, PackageHashes.sha256(raw));
            var index = CartographyPreviewPages.decode(raw);
            String pages = "/v1/map-preview-pages/" + identity + "?page=";
            var block = getBytes(client, server.localAddress().getPort(), pages + "2");
            assertEquals(200, block.statusCode());
            assertArrayEquals(java.util.Arrays.copyOfRange(contents, 2 * CartographyPreviewPages.BLOCK_BYTES,
                3 * CartographyPreviewPages.BLOCK_BYTES), CartographyPreviewPages.verify(index, 2, block.body()));
            assertThrows(IOException.class, () -> CartographyPreviewPages.verify(index, 1, block.body()));
            assertEquals(404, getBytes(client, server.localAddress().getPort(), pages + "4").statusCode());
            assertEquals(404, getBytes(client, server.localAddress().getPort(), pages + "01").statusCode());
            block.body()[0] ^= 1;
            assertThrows(IOException.class, () -> CartographyPreviewPages.verify(index, 2, block.body()));

            Path data = store.object("map-preview-archives", index.archive().sha256());
            try (var modified = new java.io.RandomAccessFile(data.toFile(), "rw")) {
                modified.seek(2L * CartographyPreviewPages.BLOCK_BYTES);
                modified.write(contents[2 * CartographyPreviewPages.BLOCK_BYTES] ^ 1);
            }
            assertEquals(500, getBytes(client, server.localAddress().getPort(), pages + "2").statusCode());
        }
    }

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
        String originalDescriptor = new String(CatalogueIndexEncoding.release(legacy), StandardCharsets.UTF_8) + "\n";
        Files.writeString(releases.resolve("legacy.json"), originalDescriptor);
        Path input = Files.createDirectory(root.resolve("first"));
        var selected = packageFixture(input, "first", "");
        var store = new CatalogueStore(root);
        assertThrows(IOException.class, () -> store.importRelease(input));
        store.migrateLegacy();
        store.importRelease(input);
        String active = store.activationId();
        assertNotNull(active);
        var reopened = new CatalogueStore(root);
        assertEquals(active, reopened.activationId());
        var config = configuration();
        try (var server = new CatalogueServer(config, CatalogueObservations.NONE, 0, 0, null); var client = HttpClient.newHttpClient()) {
            var listing = net.methanium.veiled.hosting.catalogue.json.MapReleaseIndexJson.decode(
                StrictJson.parseDocument(get(client, server.localAddress().getPort(), "/v2/maps", null).body().getBytes(StandardCharsets.UTF_8)));
            assertEquals(List.of(selected, legacy), listing);
            assertEquals(originalDescriptor, get(client, server.localAddress().getPort(), "/v1/map-releases/legacy", null).body());
            assertEquals(selected, decodeFamilies(get(client, server.localAddress().getPort(), "/v5/map-families", null))
                .getFirst().releases().getFirst().release());
        }

        Path extra = Files.createDirectory(root.resolve("extra"));
        packageFixture(extra, "extra", "");
        assertThrows(IOException.class, () -> store.importRelease(extra));
        assertEquals(active, store.activationId());
        assertFalse(Files.exists(releases.resolve("extra.json")));
        assertFalse(Files.exists(root.resolve("families.json")));
    }

    @Test void activeGenerationOwnsListingsAndFailedReloadKeepsLastValidatedIndex() throws Exception {
        var legacy = release("legacy", "", 1);
        var modern = release("modern", "", 2);
        var unlisted = release("unlisted", "", 2);
        var family = new MapFamily(new MapFamilyKey(UUID.randomUUID(), "operator", "map"), "Map",
            List.of(new IndexedMapRelease(modern, "Release 1", 1, true, 100)));
        var families = new java.util.ArrayList<>(List.of(family));
        var releases = new java.util.ArrayList<>(List.of(legacy, modern));
        for (int i = 0; i < 16; i++) {
            var extra = release("extra-" + i, "", 2);
            releases.add(extra);
            families.add(new MapFamily(new MapFamilyKey(family.key().catalogueId(), "operator-" + i, "map"), "Map " + i,
                List.of(new IndexedMapRelease(extra, "Release 1", 1, true, 100))));
        }
        Files.createDirectories(root.resolve("releases"));
        for (var release : java.util.stream.Stream.concat(releases.stream(), java.util.stream.Stream.of(unlisted)).toList()) {
            Files.write(root.resolve("releases").resolve(release.releaseId() + ".json"), CatalogueIndexEncoding.release(release));
        }
        String id = publishFixture(families, releases);
        var config = configuration();
        try (var server = new CatalogueServer(config, CatalogueObservations.NONE, 0, 0, null); var client = HttpClient.newHttpClient()) {
            assertTrue(server.ready());
            var all = get(client, server.localAddress().getPort(), "/v2/maps", null);
            assertEquals(200, all.statusCode());
            assertTrue(all.body().contains("\"legacy\""));
            assertTrue(all.body().contains("\"modern\""));
            assertFalse(all.body().contains("\"unlisted\""));
            assertFalse(get(client, server.localAddress().getPort(), "/v1/maps", null).body().contains("\"modern\""));
            assertTrue(get(client, server.localAddress().getPort(), "/v3/map-families", null).body().contains("\"modern\""));
            var firstPage = get(client, server.localAddress().getPort(), "/v4/map-families", null);
            assertEquals(200, firstPage.statusCode());
            var cursor = firstPage.headers().firstValue("Veiled-Next-Cursor").orElseThrow();
            assertEquals(families.subList(0, 16), decodeFamilies(firstPage));
            var secondPage = get(client, server.localAddress().getPort(), "/v4/map-families?cursor=" + cursor, null);
            assertEquals(families.subList(16, 17), decodeFamilies(secondPage));
            assertTrue(secondPage.headers().firstValue("Veiled-Next-Cursor").isEmpty());
            assertEquals(409, get(client, server.localAddress().getPort(), "/v4/map-families?cursor=" + "f".repeat(64) + ".16", null).statusCode());
            assertEquals(List.of(family), decodeFamilies(get(client, server.localAddress().getPort(), "/v4/map-release-family/modern", null)));
            assertEquals(404, get(client, server.localAddress().getPort(), "/v4/map-release-family/unlisted", null).statusCode());
            assertEquals(304, get(client, server.localAddress().getPort(), "/v2/maps", all.headers().firstValue("ETag").orElseThrow()).statusCode());
            assertEquals(400, get(client, server.localAddress().getPort(), "/v2/maps?compatibility=invalid", null).statusCode());

            String compatibility = java.net.URLEncoder.encode(StrictJson.GSON.toJson(modern.compatibility()), StandardCharsets.UTF_8);
            assertEquals(all.body(), get(client, server.localAddress().getPort(), "/v2/maps?compatibility=" + compatibility, null).body());
            String summaries = "/v6/map-families?compatibility=" + compatibility;
            var firstSummary = get(client, server.localAddress().getPort(), summaries, null);
            assertEquals(families.subList(0, 16), decodeFamilies(firstSummary));
            var nextSummary = firstSummary.headers().firstValue("Veiled-Next-Cursor").orElseThrow();
            var lastSummary = get(client, server.localAddress().getPort(), summaries + "&cursor=" + nextSummary, null);
            assertEquals(families.subList(16, 17), decodeFamilies(lastSummary));
            assertTrue(lastSummary.headers().firstValue("Veiled-Next-Cursor").isEmpty());
            assertTrue(lastSummary.headers().firstValue("Veiled-Previous-Cursor").isEmpty());
            var versions = get(client, server.localAddress().getPort(), "/v6/map-versions?compatibility=" + compatibility, null);
            String versionCursor = versions.headers().firstValue("Veiled-Next-Cursor").orElseThrow();
            var lastVersion = get(client, server.localAddress().getPort(), "/v6/map-versions?compatibility=" + compatibility + "&cursor=" + versionCursor, null);
            assertEquals(16, decodeVersions(versions).size());
            assertEquals(List.of(family), decodeVersions(lastVersion));
            assertTrue(lastVersion.headers().firstValue("Veiled-Next-Cursor").isEmpty());
            assertEquals(409, get(client, server.localAddress().getPort(), "/v6/map-versions?cursor=" + versionCursor, null).statusCode());
            assertEquals(List.of(family), decodeVersions(get(client, server.localAddress().getPort(), "/v6/map-versions/modern", null)));
            assertEquals(404, get(client, server.localAddress().getPort(), "/v6/map-versions/legacy", null).statusCode());
            assertEquals(200, get(client, server.localAddress().getPort(), "/v6/map-releases/legacy", null).statusCode());
            assertEquals(404, get(client, server.localAddress().getPort(), "/v6/map-releases/unlisted", null).statusCode());
            assertEquals(404, get(client, server.localAddress().getPort(), "/v2/map-releases/unlisted", null).statusCode());
            var unmatched = get(client, server.localAddress().getPort(), "/v6/map-versions?search=unmatched", null);
            assertTrue(decodeVersions(unmatched).isEmpty());
            String unmatchedCursor = unmatched.headers().firstValue("Veiled-Next-Cursor").orElseThrow();
            var exhausted = get(client, server.localAddress().getPort(), "/v6/map-versions?search=unmatched&cursor=" + unmatchedCursor, null);
            assertTrue(decodeVersions(exhausted).isEmpty());
            assertTrue(exhausted.headers().firstValue("Veiled-Next-Cursor").isEmpty());
            assertEquals(409, get(client, server.localAddress().getPort(), "/v6/map-versions?search=Map&cursor=" + unmatchedCursor, null).statusCode());
            String familyFilter = java.net.URLEncoder.encode(StrictJson.GSON.toJson(family.key()), StandardCharsets.UTF_8);
            assertEquals(List.of(family), decodeVersions(get(client, server.localAddress().getPort(), "/v6/map-versions?family=" + familyFilter, null)));
            String changedId = publishFixture(families.subList(1, families.size()), releases);
            long revisionDeadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (!get(client, server.managementLocalAddress().getPort(), "/ready", null).body().contains(changedId)) {
                assertTrue(System.nanoTime() < revisionDeadline, "Relay did not switch catalogue generation");
                Thread.sleep(20);
            }
            assertNotEquals(id, changedId);
            assertEquals(409, get(client, server.localAddress().getPort(), "/v6/map-versions?compatibility=" + compatibility + "&cursor=" + versionCursor, null).statusCode());

            Files.writeString(root.resolve("active-generation"), "f".repeat(64) + "\n");
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            HttpResponse<String> ready;
            do {
                ready = get(client, server.managementLocalAddress().getPort(), "/ready", null);
                if (ready.body().contains("\"catalogueReloadFailed\":true")) break;
                Thread.sleep(20);
            } while (System.nanoTime() < deadline);
            assertEquals(200, ready.statusCode());
            assertTrue(ready.body().contains("\"catalogueReloadFailed\":true"));
            assertTrue(ready.body().contains(changedId));
            assertEquals(all.body(), get(client, server.localAddress().getPort(), "/v2/maps", null).body());
        }
    }

    @Test void hostUsesIndexedRecommendationsAndSeeksHistoryInBothDirections() throws Exception {
        var releases = new java.util.ArrayList<MapRelease>();
        var versions = new java.util.ArrayList<IndexedMapRelease>();
        var key = new MapFamilyKey(UUID.randomUUID(), "operator", "map");
        var profile = new MapCompatibility("26.3", 1, 1, 12, MapCompatibility.LEGACY_MOVEMENT_PROFILE,
            "build", "registry", List.of("minecraft:overworld"));
        for (int i = 1; i <= 35; i++) {
            String id = "release-" + i;
            var release = new MapRelease(id, "Map", "", 4,
                new InstalledMapSelection("%064x".formatted(i), "map", 1, "world", 1), 100,
                i == 35 ? profile.withNavigationFormat(7) : profile, null);
            releases.add(release);
            versions.add(new IndexedMapRelease(release, "Release " + i, i, i == 4, 100));
        }
        Files.createDirectories(root.resolve("releases"));
        for (var release : releases) {
            Files.write(root.resolve("releases").resolve(release.releaseId() + ".json"), CatalogueIndexEncoding.release(release));
        }
        publishFixture(List.of(new MapFamily(key, "Map", versions)), releases);

        var config = configuration();
        var reload = new java.util.concurrent.atomic.AtomicReference<Runnable>();
        try (var server = new CatalogueServer(config, CatalogueObservations.NONE, 0, 0, reload::set);
                var client = HttpClient.newHttpClient()) {
            var compatible = releases.getFirst().compatibility();
            String filter = java.net.URLEncoder.encode(StrictJson.GSON.toJson(compatible), StandardCharsets.UTF_8);
            var summary = decodeFamilies(get(client, server.localAddress().getPort(), "/v6/map-families?compatibility=" + filter, null));
            assertEquals(List.of(versions.get(3)), summary.getFirst().releases());
            String capable = java.net.URLEncoder.encode(StrictJson.GSON.toJson(compatible.withRuntimePreparationFormat(1)),
                StandardCharsets.UTF_8);
            var legacyRecommendation = decodeFamilies(get(client, server.localAddress().getPort(),
                "/v6/map-families?compatibility=" + capable, null));
            assertEquals(summary, legacyRecommendation);
            String strict = java.net.URLEncoder.encode(StrictJson.GSON.toJson(compatible
                .withNavigationFormat(MapCompatibility.CORRIDOR_ENVELOPE_NAVIGATION_FORMAT)), StandardCharsets.UTF_8);
            assertEquals(summary, decodeFamilies(get(client, server.localAddress().getPort(),
                "/v6/map-families?compatibility=" + strict, null)));
            filter = java.net.URLEncoder.encode(StrictJson.GSON.toJson(compatible.withNavigationFormat(100)), StandardCharsets.UTF_8);
            var fallback = decodeFamilies(get(client, server.localAddress().getPort(), "/v6/map-families?compatibility=" + filter, null));
            assertEquals(List.of(versions.getLast()), fallback.getFirst().releases());

            String family = java.net.URLEncoder.encode(StrictJson.GSON.toJson(key), StandardCharsets.UTF_8);
            String history = "/v6/map-family-versions?family=" + family;
            var first = get(client, server.localAddress().getPort(), history, null);
            assertEquals(16, decodeVersions(first).size());
            assertEquals(20, decodeVersions(first).stream().mapToLong(row -> row.releases().getFirst().publicationSequence()).min().orElseThrow());
            var second = get(client, server.localAddress().getPort(), history + "&cursor=" + first.headers().firstValue("Veiled-Next-Cursor").orElseThrow(), null);
            assertEquals(16, decodeVersions(second).size());
            var last = get(client, server.localAddress().getPort(), history + "&cursor=" + second.headers().firstValue("Veiled-Next-Cursor").orElseThrow(), null);
            assertEquals(3, decodeVersions(last).size());
            assertTrue(last.headers().firstValue("Veiled-Next-Cursor").isEmpty());
            assertEquals(second.body(), get(client, server.localAddress().getPort(),
                history + "&cursor=" + last.headers().firstValue("Veiled-Previous-Cursor").orElseThrow(), null).body());
            assertEquals(first.body(), get(client, server.localAddress().getPort(),
                history + "&cursor=" + second.headers().firstValue("Veiled-Previous-Cursor").orElseThrow(), null).body());

            Path input = Files.createDirectory(root.resolve("newest"));
            var newest = packageFixture(input, "newest", "");
            var store = new CatalogueStore(root);
            store.importRelease(input);
            String active = store.activationId();
            reload.get().run();
            assertTrue(get(client, server.managementLocalAddress().getPort(), "/ready", null).body().contains(active));
            var oldCursor = first.headers().firstValue("Veiled-Next-Cursor").orElseThrow();
            assertEquals(409, get(client, server.localAddress().getPort(), history + "&cursor=" + oldCursor, null).statusCode());
            var current = decodeVersions(get(client, server.localAddress().getPort(), history, null));
            assertTrue(current.stream().anyMatch(row -> row.releases().getFirst().release().equals(newest)
                && row.releases().getFirst().publicationSequence() == 36));
        }
    }

    @Test void importsStreamedPackagesAndKeepsThemOutOfHistoricalIndexes() throws Exception {
        var store = new CatalogueStore(root);
        Path input = Files.createDirectory(root.resolve("streamed"));
        var release = streamedFixture(input);
        store.importRelease(input);

        var config = configuration();
        try (var server = new CatalogueServer(config, CatalogueObservations.NONE, 0, 0, null); var client = HttpClient.newHttpClient()) {
            assertEquals(404, get(client, server.localAddress().getPort(), "/v2/map-releases/streamed", null).statusCode());
            var modern = get(client, server.localAddress().getPort(), "/v3/map-releases/streamed", null);
            assertEquals(200, modern.statusCode());
            assertEquals(release, VersionedCatalogueJson.decodeRelease(StrictJson.parse(modern.body().getBytes(StandardCharsets.UTF_8))));
            var historical = get(client, server.localAddress().getPort(), "/v4/map-families", null);
            var aware = get(client, server.localAddress().getPort(), "/v5/map-families", null);
            assertEquals(406, historical.statusCode());
            assertEquals(406, get(client, server.localAddress().getPort(), "/v2/maps", null).statusCode());
            var families = net.methanium.veiled.hosting.catalogue.json.MapFamilyJson.decode(StrictJson.parse(aware.body().getBytes(StandardCharsets.UTF_8)));
            assertEquals(release, families.getFirst().releases().getFirst().release());
            String hash = release.selection().archiveSha256();
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.localAddress().getPort() + "/v1/map-packages/" + hash)).build();
            var packageBody = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(hash, PackageHashes.sha256(packageBody.body()));
        }
    }

    private static List<MapFamily> decodeFamilies(HttpResponse<String> response) throws IOException {
        return net.methanium.veiled.hosting.catalogue.json.MapFamilyJson.decode(
            StrictJson.parse(response.body().getBytes(StandardCharsets.UTF_8)));
    }

    private static List<MapFamily> decodeVersions(HttpResponse<String> response) throws IOException {
        assertEquals(200, response.statusCode());
        return MapVersionPageJson.decode(response.body().getBytes(StandardCharsets.UTF_8));
    }

    @Test void managementAdmissionIsIndependentOfDownloadSocketsAndQueue() throws Exception {
        var config = configuration();
        var workersStarted = new CountDownLatch(1);
        var releaseWorkers = new CountDownLatch(1);
        try (var server = new CatalogueServer(config, CatalogueObservations.NONE, 0, 0, null);
                var first = new Socket("127.0.0.1", server.localAddress().getPort());
                var second = new Socket("127.0.0.1", server.localAddress().getPort());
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

            var sockets = CatalogueServer.class.getDeclaredField("connections");
            sockets.setAccessible(true);
            var permits = (Semaphore) sockets.get(server);
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
                while (permits.availablePermits() != 0) Thread.sleep(5);
            });
            try (var overflow = new Socket("127.0.0.1", server.localAddress().getPort())) {
                overflow.setSoTimeout(2_000);
                assertEquals(-1, overflow.getInputStream().read());
            }
            assertEquals(200, get(client, server.managementLocalAddress().getPort(), "/ready", null).statusCode());
            assertEquals(404, get(client, server.managementLocalAddress().getPort(), "/v2/maps", null).statusCode());
        } finally {
            releaseWorkers.countDown();
        }
    }

    @Test void slowPackageReceiverDoesNotBlockAnotherContentWorker() throws Exception {
        var packages = Files.createDirectories(root.resolve("packages"));
        var archive = packages.resolve("archive");
        try (var channel = java.nio.channels.FileChannel.open(archive, java.nio.file.StandardOpenOption.CREATE_NEW,
                java.nio.file.StandardOpenOption.WRITE)) {
            channel.position(32L * 1024 * 1024 - 1);
            channel.write(java.nio.ByteBuffer.wrap(new byte[] {1}));
        }
        String hash = PackageHashes.sha256(archive);
        Files.move(archive, packages.resolve(hash));
        var config = new RelayConfiguration("127.0.0.1", 8080, root, 2, 1, 25570, 25571, 25572, 4, 8,
            RelayTransportPolicy.load(new Properties()), false, "127.0.0.1", 8081);
        try (var server = new CatalogueServer(config, CatalogueObservations.NONE, 0, 0, null); var slow = new Socket(); var fast = HttpClient.newHttpClient()) {
            slow.setReceiveBufferSize(1024);
            slow.setSoTimeout(2_000);
            slow.connect(new java.net.InetSocketAddress("127.0.0.1", server.localAddress().getPort()));
            slow.getOutputStream().write(("GET /v1/map-packages/" + hash + " HTTP/1.1\r\nHost: localhost\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            assertEquals("HTTP/1.1 200 OK", new String(slow.getInputStream().readNBytes(15), StandardCharsets.US_ASCII));
            var result = get(fast, server.localAddress().getPort(), "/v6/map-versions", null);
            assertEquals(200, result.statusCode());
            assertTrue(decodeVersions(result).isEmpty());
        }
    }

    private MapRelease packageFixture(Path directory, String identity, String description) throws IOException {
        var contents = packageContents();
        var inventory = contents.entrySet().stream().map(entry -> new net.methanium.veiled.hosting.catalogue.archive.PackageFile(
            entry.getKey(), entry.getValue().length, PackageHashes.sha256(entry.getValue()))).toList();
        var compatibility = release(identity, description, 1).compatibility();
        var manifest = new PackageManifest(PackageManifest.FORMAT, "map", 1, 1, "map", "payload/maps/map/map.json",
            PackageManifest.READINESS, compatibility, inventory, null);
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

    private MapRelease streamedFixture(Path directory) throws IOException {
        return streamedFixture(directory, null, false);
    }

    private MapRelease streamedFixture(Path directory, byte[] cartography, boolean damageTree) throws IOException {
        Path payload = Files.createDirectory(directory.resolve("payload"));
        for (var entry : packageContents().entrySet()) {
            Path path = payload.resolve(entry.getKey());
            Files.createDirectories(path.getParent());
            Files.write(path, entry.getValue());
        }
        var compatibility = release("streamed", "", 1).compatibility();
        String definition = "payload/maps/map/map.json";
        PackageFile preview = null;
        PackagePreview previewMetadata = null;
        if (cartography != null) {
            var reference = new CartographyArchiveRef(CartographyArchiveRef.LEGACY_FORMAT, cartography.length, PackageHashes.sha256(cartography));
            Path data = reference.path(payload.resolve(definition).getParent());
            Files.createDirectories(data.getParent());
            Files.write(data, cartography);
            var metadata = new com.google.gson.JsonObject();
            metadata.addProperty("schemaVersion", CartographyArchiveRef.MAP_SCHEMA);
            metadata.add(CartographyArchiveRef.FIELD, StrictJson.GSON.toJsonTree(reference));
            Files.writeString(payload.resolve(definition), metadata.toString());
            Files.createDirectory(payload.resolve("preview"));
            try (var scratch = PackageScratch.track(payload)) {
                var identity = new CartographyPreviewPages.PackageManifestIdentity("map", 1, 1, "base");
                Path tree = payload.resolve(CartographyPreviewPages.TREE_PATH);
                var index = CartographyPreviewPages.build(data, tree, reference, identity, scratch, () -> {});
                if (damageTree) {
                    try (var bytes = new java.io.RandomAccessFile(tree.toFile(), "rw")) {
                        int first = bytes.readUnsignedByte();
                        bytes.seek(0);
                        bytes.write(first ^ 1);
                    }
                }
                byte[] encoded = CartographyPreviewPages.encode(index);
                Files.write(payload.resolve(CartographyPreviewPages.ROOT_PATH), encoded);
                preview = new PackageFile(CartographyPreviewPages.ROOT_PATH, encoded.length, PackageHashes.sha256(encoded));
                previewMetadata = new PackagePreview(preview.path(), CartographyPreviewPages.FORMAT, "base");
            }
            compatibility = new MapCompatibility(compatibility.minecraftVersion(), CartographyArchiveRef.MAP_SCHEMA,
                compatibility.acousticFormat(), compatibility.navigationFormat(), compatibility.movementProfile(), "build", "registry",
                compatibility.requiredStemIds());
        }
        var limits = PackageLimits.DEFAULT;
        var inventory = PackageArchive.prepareInventory(payload, limits, () -> {});
        var manifest = new PackageManifest(PackageManifest.FORMAT_V3, "map", 1, 1, "map", definition,
            PackageManifest.READINESS, compatibility, List.of(), previewMetadata, null, inventory);
        Files.writeString(payload.resolve("package.json"), VersionedCatalogueJson.packageJson(manifest).toString());
        var archive = PackageArchive.writeStreamed(payload, manifest, directory.resolve(PackageArchive.filename(3)), limits, () -> {});
        var release = new MapRelease("streamed", "Map", "", 4, new InstalledMapSelection(archive.sha256(), "map", 1, "map", 1),
            archive.byteLength(), compatibility, preview, null, 3);
        Files.write(directory.resolve("release.json"), CatalogueIndexEncoding.release(release));
        return release;
    }

    private static java.util.TreeMap<String, byte[]> packageContents() {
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
        return contents;
    }

    private String publishFixture(List<MapFamily> familyRows, List<MapRelease> releaseRows) throws IOException {
        var directory = Files.createDirectories(root.resolve("generations"));
        byte[] families = CatalogueIndexEncoding.families(familyRows), releases = CatalogueIndexEncoding.releases(releaseRows);
        var generation = new CatalogueGeneration(PackageHashes.sha256(families), PackageHashes.sha256(releases));
        Files.write(directory.resolve(generation.families() + ".index"), families);
        Files.write(directory.resolve(generation.releases() + ".index"), releases);
        byte[] manifest = generation.encode().getBytes(StandardCharsets.US_ASCII);
        String identity = PackageHashes.sha256(manifest);
        Files.write(directory.resolve(identity + ".manifest"), manifest);
        Files.writeString(root.resolve("active-generation"), identity + "\n");
        var store = new CatalogueStore(root);
        store.migrateLegacy();
        return store.activationId();
    }

    private RelayConfiguration configuration() {
        return new RelayConfiguration("127.0.0.1", 8080, root, 1, 1, 25570, 25571, 25572, 4, 8,
            RelayTransportPolicy.load(new Properties()), false, "127.0.0.1", 8081);
    }

    private static MapRelease release(String id, String description, int version) {
        var compatibility = new MapCompatibility("26.3", 1, 1, 1, "movement", "build", "registry", List.of("minecraft:overworld"));
        return new MapRelease(id, "Map", description, 4,
            new InstalledMapSelection("0".repeat(64), "map", 1, "world", 1), 100, compatibility, null, null, version);
    }

    private static HttpResponse<String> get(HttpClient client, int port, String path, String etag) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(2));
        if (etag != null) request.header("If-None-Match", etag);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<byte[]> getBytes(HttpClient client, int port, String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(2));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }
}

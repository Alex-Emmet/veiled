package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.apache.commons.compress.archivers.zip.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PackageArchiveTest {
    @TempDir Path temporary;
    private final MapCompatibility compatibility = new MapCompatibility("26.3", 8, 10, 2, "player-v5", "build", "registries", List.of("minecraft:overworld"));

    @Test void verifiesExactInventoryBeforeReturningAPackage() throws Exception {
        Path archive = archive(null, 0);
        var release = release(archive);
        Path staging = Files.createDirectory(temporary.resolve("valid"));
        var manifest = PackageArchive.extract(archive, staging, release, PackageLimits.DEFAULT, () -> false);
        assertEquals("map", manifest.mapId());
        Path metadata = staging.resolve(manifest.definitionPath());
        Files.writeString(metadata, "altered");
        assertThrows(IOException.class, () -> PackageArchive.validate(staging, release, PackageLimits.DEFAULT));
    }

    @Test void readsTheHistoricalVersionTwoZipContract() throws Exception {
        Path archive = archive(PackageManifest.FORMAT_V2, null, 0);
        var legacy = release(archive);
        var release = new MapRelease(legacy.releaseId(), legacy.displayName(), legacy.description(), legacy.capacity(),
            legacy.selection(), legacy.archiveBytes(), legacy.compatibility(), null, null, 2);
        Path staging = Files.createDirectory(temporary.resolve("version-two"));
        assertEquals(PackageManifest.FORMAT_V2,
            PackageArchive.extract(archive, staging, release, PackageLimits.DEFAULT, () -> false).format());
    }

    @Test void rejectsTraversalDuplicatesCaseCollisionsAndSymlinksEvenWithAnAuthenticatedArchiveHash() throws Exception {
        for (String extra : List.of("../escape", "payload/maps/map/map.json", "payload/maps/MAP/other", "preview/link")) {
            Path archive = archive(extra, extra.equals("preview/link") ? 0120777 : 0);
            Path staging = Files.createTempDirectory(temporary, "invalid-");
            assertThrows(IOException.class, () -> PackageArchive.extract(archive, staging, release(archive), PackageLimits.DEFAULT, () -> false), extra);
        }
        assertFalse(Files.exists(temporary.resolve("escape")));
    }

    @Test void enforcesExpansionLimitsAndCancellation() throws Exception {
        Path archive = archive(null, 0);
        var release = release(archive);
        var limits = new PackageLimits(32, PackageLimits.DEFAULT.maximumArchiveBytes(), 4, 1024 * 1024, 1024 * 1024);
        assertThrows(IOException.class, () -> PackageArchive.extract(archive, Files.createTempDirectory(temporary, "budget-"), release, limits, () -> false));
        assertThrows(java.util.concurrent.CancellationException.class, () -> PackageArchive.extract(archive,
            Files.createTempDirectory(temporary, "cancel-"), release, PackageLimits.DEFAULT, () -> true));
    }

    @Test void streamsAnInventoryAcrossSortRunsAndChecksTheInstalledReleaseDigest() throws Exception {
        var fixture = streamedArchive(2_060);
        var release = fixture.release();
        Path staging = Files.createDirectory(temporary.resolve("streamed"));
        assertEquals(release.archiveBytes() - Long.BYTES - Integer.BYTES,
            PackageArchive.expandedBytes(fixture.archive(), PackageLimits.DEFAULT));
        var manifest = PackageArchive.extract(fixture.archive(), staging, release, PackageLimits.DEFAULT, () -> false);
        assertEquals(PackageManifest.FORMAT_V3, manifest.format());
        assertTrue(manifest.files().isEmpty());
        assertEquals(2_069, manifest.inventory().records());
        assertEquals(release, VersionedCatalogueJson.decodeRelease(VersionedCatalogueJson.releaseJson(release)));

        var root = staging.resolve("package.json");
        Files.writeString(root, Files.readString(root).replace("player-v5", "player-v6"));
        assertThrows(IOException.class, () -> PackageArchive.validate(staging, release, PackageLimits.DEFAULT));
    }

    @Test void routingHintsRequireThePinnedStreamedProfile() throws IOException {
        for (int format : List.of(10, 11)) assertPinnedProfile(format);
    }

    private void assertPinnedProfile(int format) throws IOException {
        var compiled = compatibility.withNavigationFormat(format);
        var inventory = new PackageManifest.Inventory(1, 1, PackageHashes.sha256(new byte[1]), 1);
        var manifest = new PackageManifest(PackageManifest.FORMAT_V3, "map", 4, 3, "map", "payload/maps/map/map.json",
            PackageManifest.PINNED_READINESS, compiled, List.of(), null, null, inventory);
        assertTrue(VersionedCatalogueJson.decodePackage(VersionedCatalogueJson.packageJson(manifest)).hasPinnedNavigation());
        assertThrows(IllegalArgumentException.class,
            () -> new PackageManifest(PackageManifest.FORMAT_V3, "map", 4, 3, "map", "payload/maps/map/map.json",
                PackageManifest.READINESS, compiled, List.of(), null, null, inventory));
    }

    @Test void streamedExtractionMetersDeclaredExpansionAndRejectsCancelledOrCorruptArchives() throws Exception {
        var fixture = streamedArchive(0);
        var release = fixture.release();
        var limits = new PackageLimits(10, PackageLimits.DEFAULT.maximumArchiveBytes(), 1024 * 1024, 1024 * 1024, 1024);
        assertThrows(IOException.class, () -> PackageArchive.expandedBytes(fixture.archive(), limits));

        var staging = Files.createDirectory(temporary.resolve("cancel-stream"));
        var cancel = new java.util.concurrent.atomic.AtomicBoolean();
        assertThrows(java.util.concurrent.CancellationException.class, () -> PackageArchive.extract(fixture.archive(), staging,
            release, PackageLimits.DEFAULT, cancel::get, phase -> {
                if (phase == net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase.EXTRACTING) cancel.set(true);
            }));
        assertFalse(Files.exists(staging.resolve("package.json")));

        byte[] broken = Files.readAllBytes(fixture.archive());
        broken[broken.length - 1] ^= 1;
        Files.write(fixture.archive(), broken);
        var forgedRelease = streamedRelease(PackageHashes.sha256(broken), broken.length);
        assertThrows(IOException.class, () -> PackageArchive.extract(fixture.archive(), staging, forgedRelease, PackageLimits.DEFAULT, () -> false));
        assertTrue(Files.exists(fixture.source().resolve("payload/maps/map/map.json")));
    }

    private record Streamed(Path source, Path archive, MapRelease release) {}

    private Streamed streamedArchive(int extraFiles) throws Exception {
        Path source = Files.createDirectory(temporary.resolve("stream-source"));
        var contents = contents();
        for (int i = 0; i < extraFiles; i++) {
            contents.put("payload/worlds/templates/bWFw/revisions/3/dimension/region/c." + i + ".0.mcc", new byte[0]);
        }
        for (var entry : contents.entrySet()) {
            Path target = source.resolve(entry.getKey());
            Files.createDirectories(target.getParent());
            Files.write(target, entry.getValue());
        }
        var inventory = PackageArchive.prepareInventory(source, PackageLimits.DEFAULT, () -> {});
        var manifest = new PackageManifest(PackageManifest.FORMAT_V3, "map", 4, 3, "map", "payload/maps/map/map.json",
            PackageManifest.READINESS, compatibility, List.of(), null, null, inventory);
        Files.writeString(source.resolve("package.json"), VersionedCatalogueJson.packageJson(manifest).toString());
        Path archive = temporary.resolve("stream.vmp");
        var content = PackageArchive.writeStreamed(source, manifest, archive, PackageLimits.DEFAULT, () -> {});
        return new Streamed(source, archive, streamedRelease(content.sha256(), content.byteLength()));
    }

    private MapRelease streamedRelease(String hash, long bytes) {
        var selection = new InstalledMapSelection(hash, "map", 4, "map", 3);
        return new MapRelease("release", "Map", "", 4, selection, bytes, compatibility, null, null, 3);
    }

    private Path archive(String extra, int mode) throws Exception {
        return archive(PackageManifest.FORMAT, extra, mode);
    }

    private Path archive(String format, String extra, int mode) throws Exception {
        Path input = Files.createTempDirectory(temporary, "input-");
        var contents = contents();
        var inventory = new ArrayList<PackageFile>();
        for (var entry : contents.entrySet()) {
            Path file = input.resolve(entry.getKey());
            Files.createDirectories(file.getParent());
            Files.write(file, entry.getValue());
            inventory.add(new PackageFile(entry.getKey(), entry.getValue().length, PackageHashes.sha256(file)));
        }
        var manifest = new PackageManifest(format, "map", 4, 3, "map", "payload/maps/map/map.json",
            PackageManifest.READINESS, compatibility, inventory, null);
        contents.put("package.json", StrictJson.GSON.toJson(manifest).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Path archive = Files.createTempFile(temporary, "archive-", ".zip");
        try (var zip = new ZipArchiveOutputStream(archive)) {
            for (var entry : contents.entrySet()) {
                zip.putArchiveEntry(new ZipArchiveEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeArchiveEntry();
            }
            if (extra != null) {
                var entry = new ZipArchiveEntry(extra);
                if (mode != 0) entry.setUnixMode(mode);
                zip.putArchiveEntry(entry);
                zip.write(new byte[] {1});
                zip.closeArchiveEntry();
            }
        }
        return archive;
    }

    private static Map<String, byte[]> contents() {
        String revision = "bWFw/revisions/3";
        Map<String, byte[]> files = new TreeMap<>();
        files.put("payload/maps/map/map.json", "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        for (String kind : List.of("templates", "match-templates")) {
            String prefix = "payload/worlds/" + kind + "/" + revision + "/";
            files.put(prefix + "stem", "minecraft:overworld".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            files.put(prefix + "manifest.json", "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            files.put(prefix + "dimension/region/r.0.0.mca", new byte[] {1});
        }
        files.put("payload/worlds/acoustics/" + revision + ".bin", new byte[] {2});
        files.put("payload/worlds/navigation/" + revision + ".bin", new byte[] {3});
        return files;
    }

    private MapRelease release(Path archive) throws IOException {
        return new MapRelease("release", "Map", "", 4,
            new InstalledMapSelection(PackageHashes.sha256(archive), "map", 4, "map", 3), Files.size(archive), compatibility, null);
    }
}

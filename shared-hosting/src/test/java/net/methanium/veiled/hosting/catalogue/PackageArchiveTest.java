package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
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

    private Path archive(String extra, int mode) throws Exception {
        Path input = Files.createTempDirectory(temporary, "input-");
        String revision = "bWFw/revisions/3";
        Map<String, byte[]> contents = new TreeMap<>();
        contents.put("payload/maps/map/map.json", "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        for (String kind : List.of("templates", "match-templates")) {
            String prefix = "payload/worlds/" + kind + "/" + revision + "/";
            contents.put(prefix + "stem", "minecraft:overworld".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            contents.put(prefix + "manifest.json", "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            contents.put(prefix + "dimension/region/r.0.0.mca", new byte[] {1});
        }
        contents.put("payload/worlds/acoustics/" + revision + ".bin", new byte[] {2});
        contents.put("payload/worlds/navigation/" + revision + ".bin", new byte[] {3});
        var inventory = new ArrayList<PackageFile>();
        for (var entry : contents.entrySet()) {
            Path file = input.resolve(entry.getKey());
            Files.createDirectories(file.getParent());
            Files.write(file, entry.getValue());
            inventory.add(new PackageFile(entry.getKey(), entry.getValue().length, PackageHashes.sha256(file)));
        }
        var manifest = new PackageManifest(PackageManifest.FORMAT, "map", 4, 3, "map", "payload/maps/map/map.json",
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

    private MapRelease release(Path archive) throws IOException {
        return new MapRelease("release", "Map", "", 4,
            new InstalledMapSelection(PackageHashes.sha256(archive), "map", 4, "map", 3), Files.size(archive), compatibility, null);
    }
}

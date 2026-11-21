package net.methanium.veiled.map.packageio;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RepairJournalRecoveryTest {
    private static final String DIGEST = "a".repeat(64);
    private static final String QUARANTINE = ".repair-" + DIGEST + "-123e4567-e89b-12d3-a456-426614174000";
    @TempDir Path directory;

    private static MapRelease release(String digest) {
        return new MapRelease(digest, "Map", "", 4, new InstalledMapSelection(digest, "map", 1, "world", 1), 100,
            new MapCompatibility("26.3", 8, 10, 3, "player-v5", "build", "registries", List.of("minecraft:overworld")), null);
    }

    private Path writeJournal(Path packages, long schema, MapRelease release, String staging, String quarantine) throws IOException {
        String json = StrictJson.GSON.toJson(java.util.Map.of(
            "schema", schema, "release", release, "staging", staging, "quarantine", quarantine));
        return Files.writeString(Files.createDirectories(packages.resolveSibling("packages-receipts"))
            .resolve(DIGEST + ".repair.json"), json);
    }

    @Test void unsafeOrForeignJournalsNeverReachFilesystemMutation() throws IOException {
        Path packages = Files.createDirectories(directory.resolve("packages"));
        Path sibling = Files.createDirectories(directory.resolve("sibling").resolve("payload"));
        Path target = Files.createDirectories(packages.resolve(DIGEST));
        Files.writeString(target.resolve("marker"), "installed");
        Path staged = Files.createDirectories(packages.resolve(".install-prepared").resolve("payload"));
        var registry = new InstalledPackageRegistry(packages);
        record Case(long schema, MapRelease release, String staging, String quarantine) {}
        for (var invalid : List.of(
                new Case(1, release(DIGEST), "../sibling/payload", QUARANTINE),
                new Case(1, release(DIGEST), "..\\sibling\\payload", QUARANTINE),
                new Case(1, release(DIGEST), ".install-prepared/\\payload", QUARANTINE),
                new Case(1, release(DIGEST), directory.resolve("sibling/payload").toString(), QUARANTINE),
                new Case(2, release(DIGEST), ".install-prepared\\payload", QUARANTINE),
                new Case(3, release(DIGEST), ".install-prepared/payload", QUARANTINE),
                new Case(2, release(DIGEST), ".install-prepared/payload", "../" + QUARANTINE),
                new Case(2, release(DIGEST), ".install-prepared/payload", ".repair-" + "b".repeat(64) + "-123e4567-e89b-12d3-a456-426614174000"),
                new Case(2, release("b".repeat(64)), ".install-prepared/payload", QUARANTINE))) {
            Path journal = writeJournal(packages, invalid.schema(), invalid.release(), invalid.staging(), invalid.quarantine());
            String bytes = Files.readString(journal);
            assertThrows(IOException.class, registry::reconcileRepairs, invalid.toString());
            assertEquals(bytes, Files.readString(journal), "A rejected journal is retained unchanged for retry");
            assertTrue(Files.isDirectory(sibling) && Files.isDirectory(staged));
            assertEquals("installed", Files.readString(target.resolve("marker")));
            assertFalse(Files.exists(packages.resolve(QUARANTINE)));
            assertFalse(Files.exists(packages.resolveSibling("packages-receipts").resolve(DIGEST + ".json")));
        }
    }
}

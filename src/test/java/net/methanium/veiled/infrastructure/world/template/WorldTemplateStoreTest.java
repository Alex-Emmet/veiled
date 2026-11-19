package net.methanium.veiled.infrastructure.world.template;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorldTemplateStoreTest {
    @TempDir Path temp;

    @Test
    void publishingNewRevisionDoesNotReplaceOldRevision() throws Exception {
        WorldTemplateStore store = new WorldTemplateStore(temp.resolve("templates"));
        Path first = createDimension(temp.resolve("source1"), "first");
        Path second = createDimension(temp.resolve("source2"), "second");

        store.publish("village", 1, first, "minecraft:overworld");
        store.publish("village", 2, second, "minecraft:overworld");

        assertTrue(store.exists("village", 1));
        assertTrue(store.exists("village", 2));
        assertTrue(Files.exists(store.require("village", 1).dimension().resolve("region/region.txt")));
        assertTrue(Files.exists(store.require("village", 2).dimension().resolve("region/region.txt")));
    }

    @Test
    void existingRevisionCannotBeOverwritten() throws Exception {
        WorldTemplateStore store = new WorldTemplateStore(temp.resolve("templates"));
        Path source = createDimension(temp.resolve("source"), "content");
        store.publish("village", 1, source, "minecraft:overworld");

        assertThrows(IllegalStateException.class,
            () -> store.publish("village", 1, source, "minecraft:overworld"));
    }

    @Test
    void failedPublicationLeavesNoRevisionOrStagingDirectory() throws Exception {
        WorldTemplateStore store = new WorldTemplateStore(temp.resolve("templates"));
        Files.createDirectories(temp.resolve("templates"));
        Path invalidSource = temp.resolve("invalid");
        Files.createDirectories(invalidSource);

        assertThrows(IllegalArgumentException.class,
            () -> store.publish("village", 1, invalidSource, "minecraft:overworld"));

        assertFalse(store.exists("village", 1));
        try (var paths = Files.walk(temp.resolve("templates"))) {
            assertTrue(paths.noneMatch(path -> path.getFileName().toString().contains(".staging-")));
        }
    }

    @Test
    void rejectsMissingOrEmptyRegionFiles() throws Exception {
        WorldTemplateStore store = new WorldTemplateStore(temp.resolve("templates"));
        Path source = Files.createDirectories(temp.resolve("empty/region")).getParent();
        assertThrows(IllegalStateException.class,
            () -> store.publish("empty", 1, source, "minecraft:overworld"));
        Files.writeString(source.resolve("region/region.txt"), "not a region file");
        assertThrows(IllegalStateException.class,
            () -> store.publish("empty", 1, source, "minecraft:overworld"));
        assertFalse(store.exists("empty", 1));
    }

    @Test
    void enumeratesOnlyNumericRevisionDirectories(@TempDir Path directory) throws Exception {
        WorldTemplateStore store = new WorldTemplateStore(directory.resolve("templates"));
        Path source = createDimension(directory.resolve("source"), "content");
        store.publish("village", 1, source, "minecraft:overworld");
        store.publish("village", 2, source, "minecraft:overworld");
        store.publish("village", 3, source, "minecraft:overworld");
        assertEquals(java.util.Set.of(1L, 2L, 3L), store.revisions("village"));
        store.delete("village", 2);
        assertEquals(java.util.Set.of(1L, 3L), store.revisions("village"));
        assertEquals(java.util.Set.of(), store.revisions("missing"));
    }

    @Test void recoveryQuarantinesPartialStagingButPreservesCommittedRevisions() throws Exception {
        var root = temp.resolve("templates");
        var store = new WorldTemplateStore(root);
        store.publish("village", 1, createDimension(temp.resolve("source"), "committed"), "minecraft:overworld");
        Path revisions = store.require("village", 1).dimension().getParent().getParent();
        Path abandoned = Files.createDirectories(revisions.resolve("2.staging-abandoned/dimension/region"));
        Files.writeString(abandoned.resolve("partial.mca"), "partial");
        store.cleanupOrphanedStaging();
        assertFalse(Files.exists(revisions.resolve("2.staging-abandoned")));
        assertFalse(store.exists("village", 2));
        try (var paths = Files.walk(root.resolve("recovery/staging"))) {
            Path quarantined = paths.filter(path -> path.getFileName().toString().equals("partial.mca")).findFirst().orElseThrow();
            assertTrue(Files.exists(quarantined.getParent().getParent().getParent().resolve("recovery.json")));
        }
        assertTrue(store.exists("village", 1));
        assertEquals("committed", Files.readString(store.require("village", 1).dimension().resolve("region/region.txt")));
    }

    @Test void cancelledCopyPreservesPriorTemplateAndRemovesStaging() throws Exception {
        var root = temp.resolve("templates");
        var store = new WorldTemplateStore(root);
        var source = createDimension(temp.resolve("source"), "original");
        store.publish("village", 1, source, "minecraft:overworld");
        assertThrows(java.util.concurrent.CancellationException.class,
            () -> store.publish("village", 2, source, "minecraft:overworld", () -> true));
        assertTrue(store.exists("village", 1));
        assertFalse(store.exists("village", 2));
        try (var paths = Files.walk(root)) {
            assertTrue(paths.noneMatch(path -> path.getFileName().toString().contains(".staging-")));
        }
    }

    private static Path createDimension(Path root, String contents) throws Exception {
        Files.createDirectories(root);
        Files.createDirectories(root.resolve("region"));
        Files.writeString(root.resolve("region/region.txt"), contents);
        Files.writeString(root.resolve("region/r.0.0.mca"), contents);
        return root;
    }

    @Test void manifestDetectsMissingTruncatedAndSameLengthCorruption() throws Exception {
        var store = new WorldTemplateStore(temp.resolve("templates"));
        store.publish("village", 1, createDimension(temp.resolve("source"), "original"), "minecraft:overworld");
        Path file = store.require("village", 1).dimension().resolve("region/region.txt");
        assertTrue(store.validate("village", 1, true).valid());
        Files.writeString(file, "corrupt!");
        assertTrue(store.validate("village", 1).valid());
        assertFalse(store.validate("village", 1, true).valid());
        Files.writeString(file, "short");
        assertFalse(store.validate("village", 1).valid());
        Files.delete(file);
        assertFalse(store.validate("village", 1).valid());
        assertTrue(store.exists("village", 1));
    }

    @Test void legacyRevisionRemainsUnverifiedUntilANewRevisionIsPublished() throws Exception {
        var store = new WorldTemplateStore(temp.resolve("templates"));
        store.publish("village", 1, createDimension(temp.resolve("source"), "legacy"), "minecraft:overworld");
        var legacy = store.require("village", 1);
        Files.delete(legacy.dimension().getParent().resolve("manifest.json"));
        assertFalse(store.hasManifest("village", 1));
        assertFalse(store.validate("village", 1, true).valid());
        store.publish("village", 2, legacy.dimension(), legacy.stemSourceId());
        assertTrue(store.validate("village", 2, true).valid());
        assertFalse(store.hasManifest("village", 1));
    }
}

package net.methanium.veiled.world;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    private static Path createDimension(Path root, String contents) throws Exception {
        Files.createDirectories(root);
        Files.createDirectories(root.resolve("region"));
        Files.writeString(root.resolve("region/region.txt"), contents);
        return root;
    }
}

package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapRepositoryTest {
    @TempDir Path root;

    @Test
    void failedTopLevelReloadKeepsPreviousSnapshot() throws Exception {
        Path directory = root.resolve("maps");
        MapStore store = new MapStore(directory);
        MapRepository repository = new MapRepository(store, new MapValidationService());
        repository.save(MapStoreTest.map("village", 1));
        Files.move(directory, root.resolve("old-maps"));
        Files.writeString(directory, "not a directory");

        assertThrows(IllegalStateException.class, repository::reload);
        assertEquals(1L, repository.require("village").revision());
    }
}

package net.methanium.veiled.map;

import net.methanium.veiled.map.fixtures.MapFixtures;

import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        repository.save(MapFixtures.map("village", 1));
        Files.createDirectories(directory.resolve("broken"));
        Files.writeString(directory.resolve("broken/map.json"), "{ broken");
        repository.reload();
        var previousProblems = repository.loadProblems();
        Files.move(directory, root.resolve("old-maps"));
        Files.writeString(directory, "not a directory");

        var failure = assertThrows(net.methanium.veiled.map.persistence.MapStorageException.class, repository::reload);
        assertEquals(net.methanium.veiled.map.persistence.MapStorageException.Kind.STORAGE_FAILURE, failure.kind());
        assertEquals(1L, repository.require("village").revision());
        assertEquals(previousProblems, repository.loadProblems());
    }

    private MapStore publishedVillageStore() throws java.io.IOException {
        var store = new MapStore(root.resolve("maps"));
        store.save(MapFixtures.map("village", 1));
        return store;
    }

    @Test
    void invalidPublishedDefinitionIsDiagnosticAndEditableButNotSelectable() throws Exception {
        Path directory = root.resolve("maps");
        MapStore store = publishedVillageStore();
        Path metadata = directory.resolve("village/map.json");
        var json = com.google.gson.JsonParser.parseString(Files.readString(metadata)).getAsJsonObject();
        json.getAsJsonObject("gameDefaults").addProperty("voterTurnStepTicks", 0);
        Files.writeString(metadata, json.toString());

        var repository = new MapRepository(store, new MapValidationService());
        assertNull(repository.get("village"));
        assertEquals("village", repository.loadProblems().getFirst().id());
        assertEquals("village", repository.getEditable("village").id());
        assertTrue(repository.hasKnownId("village"));
    }

    @Test
    void brokenDraftDoesNotHidePublishedMap() throws Exception {
        Path directory = root.resolve("maps");
        MapStore store = publishedVillageStore();
        Files.writeString(directory.resolve("village/draft.json"), "{ broken");

        var repository = new MapRepository(store, new MapValidationService());
        assertEquals(1L, repository.require("village").revision());
        assertEquals(1, repository.loadProblems().size());
        assertEquals("draft.json", repository.loadProblems().getFirst().filename());
    }
}

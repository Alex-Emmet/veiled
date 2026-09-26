package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapStoreTest {
    @TempDir Path root;

    @Test
    void rejectsMismatchedDirectoryAndBrokenNeighborsWithoutChangingOrder() throws Exception {
        MapStore store = new MapStore(root);
        store.save(map("zulu", 1));
        store.save(map("alpha", 1));
        Files.createDirectories(root.resolve("missing"));
        Files.createDirectories(root.resolve("broken"));
        Files.writeString(root.resolve("broken/map.json"), "{");
        Files.createDirectories(root.resolve("wrong"));
        Files.writeString(root.resolve("wrong/map.json"), Files.readString(root.resolve("alpha/map.json")));

        assertEquals(List.of("alpha", "zulu"), store.loadAll().current().stream().map(MapDefinition::id).toList());
    }

    static MapDefinition map(String id, long revision) {
        PositionRegion position = new PositionRegion(0, 64, 0, 0, 0, 1);
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
            new CircularPlayArea(0, 0, 32), position,
            List.of(new PlayerSlot(position, position)), List.of(position), revision);
    }
}

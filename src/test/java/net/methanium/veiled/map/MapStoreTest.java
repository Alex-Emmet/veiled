package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigEditor;
import net.methanium.veiled.config.GameConfigs;
import net.methanium.veiled.config.GameSettingKey;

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

    @Test
    void gameDefaultsRoundTrip() throws Exception {
        MapStore store = new MapStore(root);
        GameConfig custom = GameConfigEditor.set(GameConfigs.standard(), GameSettingKey.FREE_DAY_TICKS, "9000");
        MapDefinition original = withDefaults(map("custom", 1), custom);
        store.save(original);
        MapDefinition loaded = store.loadAll().current().getFirst();
        assertEquals(custom, loaded.gameDefaults());
    }

    static MapDefinition map(String id, long revision) {
        PositionRegion position = new PositionRegion(0, 64, 0, 0, 0, 1);
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
            new CircularPlayArea(0, 0, 32), position,
            List.of(new PlayerSlot(position, position)), List.of(position), GameConfigs.standard(), revision);
    }

    private static MapDefinition withDefaults(MapDefinition map, GameConfig defaults) {
        return new MapDefinition(map.schemaVersion(), map.id(), map.displayName(), map.worldTemplateId(),
            map.playArea(), map.daySpawn(), map.playerSlots(), map.executionPositions(), defaults, map.revision());
    }
}

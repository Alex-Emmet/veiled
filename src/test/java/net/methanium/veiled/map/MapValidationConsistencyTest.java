package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.world.WorldState;

final class MapValidationConsistencyTest {
    @Test
    void compatibilityUsesAuthoritativeMatchValidation() {
        MapValidationService validation = new MapValidationService();
        MapDefinition map = malformedMap();
<<<<<<< HEAD
        GameConfig config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1, 1, 1, 1, 1, 1, 1, 1, 1);
=======
        GameConfig config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac

        var direct = validation.validateMatch(map, 1, config, WorldState.UNAVAILABLE);
        var compatibility = new MapCompatibilityAnalyzer(validation)
            .analyze(map, 1, config, WorldState.UNAVAILABLE).validation();

        assertEquals(direct.issues(), compatibility.issues());
        assertTrue(compatibility.issues().stream().anyMatch(issue -> issue.code().equals("map.world.unavailable")));
    }

    private static MapDefinition malformedMap() {
        PlayerSlot slot = new PlayerSlot(region(9, 2), region(0, 1));
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "minecraft:overworld",
            new CircularPlayArea(0, 0, 10), region(0, 1), List.of(slot),
            List.of(region(0, 1)), 1);
    }

    private static PositionRegion region(double x, double radius) {
        return new PositionRegion(x, 0, 0, 0, 0, radius);
    }
}

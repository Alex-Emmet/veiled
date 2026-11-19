package net.methanium.veiled.map;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.MapCapacity;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.publication.MapCompatibilityAnalyzer;
import net.methanium.veiled.map.publication.MapValidationService;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.infrastructure.world.WorldState;

final class MapValidationConsistencyTest {
    @Test
    void compatibilityUsesAuthoritativeMatchValidation() {
        MapValidationService validation = new MapValidationService();
        MapDefinition map = malformedMap();
        GameConfig config = net.methanium.veiled.config.model.GameConfigs.standard();

        var direct = validation.validateMatch(map, 1, config, WorldState.UNAVAILABLE);
        var compatibility = new MapCompatibilityAnalyzer(validation)
            .analyze(map, 1, config, WorldState.UNAVAILABLE).validation();

        assertEquals(direct.issues(), compatibility.issues());
        assertTrue(compatibility.issues().stream().anyMatch(issue -> issue.code().equals("map.world.unavailable")));
    }

    @Test
    void executionCapacityWarningUsesResolvedConfiguration() {
        var validation = new MapValidationService();
        var draft = MapDraft.from(malformedMap());
        draft.addExecutionPosition(region(2, 1));
        var map = draft.build(2);
        for (int configured : new int[] {1, 2, 3}) {
            var config = net.methanium.veiled.config.model.GameConfigEditor.set(map.gameDefaults(),
                net.methanium.veiled.config.settings.GameSettingKey.CONFIGURED_EXECUTION_SLOTS,
                Integer.toString(configured));
            var report = validation.validateMatch(map, 1, config, WorldState.AVAILABLE);
            var warnings = report.issues().stream()
                .filter(issue -> issue.code().equals("map.capacity.execution_clamped")).toList();
            assertEquals(configured > 2 ? 1 : 0, warnings.size());
            assertEquals(Math.min(configured, 2), MapCapacity.executionSlots(map, config));
            if (!warnings.isEmpty()) {
                assertEquals(net.methanium.veiled.map.validation.IssueSeverity.WARNING, warnings.getFirst().severity());
                assertEquals("configuredExecutionSlots", warnings.getFirst().path());
                assertEquals(List.of("3", "2", "2"), warnings.getFirst().arguments());
            }
        }
    }

    @Test
    void editorWarningUsesDefaultsWhileMatchUsesOverride() {
        var draft = MapDraft.from(malformedMap());
        draft.setGameDefaults(net.methanium.veiled.config.model.GameConfigEditor.set(draft.gameDefaults(),
            net.methanium.veiled.config.settings.GameSettingKey.CONFIGURED_EXECUTION_SLOTS, "2"));
        var map = draft.build(2);
        var validation = new MapValidationService();
        for (boolean full : new boolean[] {false, true}) {
            var warnings = validation.validateDefinition(map, full).issues().stream()
                .filter(issue -> issue.code().equals("map.capacity.execution_clamped")).toList();
            assertEquals(1, warnings.size());
            assertEquals("gameDefaults.configuredExecutionSlots", warnings.getFirst().path());
        }
        var resolved = net.methanium.veiled.config.model.GameConfigEditor.set(map.gameDefaults(),
            net.methanium.veiled.config.settings.GameSettingKey.CONFIGURED_EXECUTION_SLOTS, "1");
        assertTrue(validation.validateMatch(map, 1, resolved, WorldState.AVAILABLE).issues().stream()
            .noneMatch(issue -> issue.code().equals("map.capacity.execution_clamped")));
        draft.clearExecutionPositions();
        assertTrue(validation.validateDefinition(draft.build(3)).issues().stream()
            .noneMatch(issue -> issue.code().equals("map.capacity.execution_clamped")));
    }

    private static MapDefinition malformedMap() {
        PlayerSlot slot = new PlayerSlot(region(9, 2), region(0, 1));
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "minecraft:overworld",
            new CircularPlayArea(0, 0, 10), region(0, 1), List.of(slot),
            List.of(region(0, 1)), net.methanium.veiled.config.model.GameConfigs.standard(), 1);
    }

    private static PositionRegion region(double x, double radius) {
        return new PositionRegion(x, 0, 0, 0, 0, radius);
    }
}

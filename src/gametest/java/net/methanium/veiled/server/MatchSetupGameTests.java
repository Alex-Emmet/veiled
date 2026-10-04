package net.methanium.veiled.server;

import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.config.ConfigStore;
import net.methanium.veiled.config.GameConfigOverrides;
import net.methanium.veiled.config.GameConfigs;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.map.CircularPlayArea;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.map.VerticalPlayBounds;
import net.methanium.veiled.network.view.MatchSetupIssueView;
import net.minecraft.gametest.framework.GameTestHelper;

public final class MatchSetupGameTests {
    @GameTest public void projectionMatchesPreflightAndMapSwitchPersistsAtomically(GameTestHelper helper) throws Exception {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var previous = manager.waitingConfig();
        String id = "setup_" + UUID.randomUUID().toString().replace("-", "");
        var origin = new PositionRegion(0, 80, 0, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, "Setup test", id,
            new CircularPlayArea(0, 0, 3), new VerticalPlayBounds(70, 90), origin,
            List.of(new net.methanium.veiled.map.PlayerSlot(origin, origin)), List.of(origin), GameConfigs.standard(), 1, origin);
        var path = FabricLoader.getInstance().getConfigDir().resolve("veiled/waiting.json");
        boolean existed = Files.exists(path);
        byte[] originalFile = existed ? Files.readAllBytes(path) : null;
        manager.maps().save(map);
        var defaults = net.methanium.veiled.config.GameConfigBuilder.from(GameConfigs.standard());
        defaults.voterTurnMinTicks = 10;
        defaults.voterTurnMaxTicks = 20;
        var other = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id + "_other", "Other setup test", id + "_other",
            map.playArea(), map.verticalBounds(), origin, map.playerSlots(), map.executionPositions(), defaults.build(), 1, origin);
        manager.maps().save(other);
        try {
            manager.configuration.waitingConfig = new WaitingConfig(id, previous.roster(), GameConfigOverrides.none());
            manager.setGameOverride(GameSettingKey.FREE_DAY_TICKS, "7m");
            manager.selectMap(id, false);
            helper.assertTrue(GameSettingKey.FREE_DAY_TICKS.overrideValue(manager.waitingConfig().gameOverrides()) != null,
                "Map switch must retain overrides when requested");
            helper.assertTrue(ConfigStore.loadWaitingConfig().equals(manager.waitingConfig()), "Persisted config must match final selection");
            var setup = manager.matchSetupView();
            var selected = setup.selectedMap();
            var expected = manager.checkStart().issues().stream()
                .filter(issue -> !List.of("runtime", "roster", "players", "config", "mapId").contains(issue.path()))
                .map(issue -> new MatchSetupIssueView(issue.severity(), issue.code(), issue.path(), issue.arguments())).toList();
            helper.assertTrue(selected.issues().equals(expected), "Picker map issues must exactly match map-specific startup issues");
            helper.assertTrue(!selected.compatible(), "Unavailable map with missing acoustics must be incompatible");
            helper.assertTrue(setup.timingOverrideCount() == 1 && setup.overrideCount() == 1, "Projection must classify overrides");
            manager.setGameOverride(GameSettingKey.VOTER_TURN_MIN_TICKS, "3s");
            var incompatible = manager.matchSetupView().maps().stream().filter(option -> option.id().equals(other.id())).findFirst().orElseThrow();
            helper.assertTrue(incompatible.issues().stream().anyMatch(issue -> issue.code().equals("game.config.invalid")),
                "Cross-map overrides must report invalid effective configuration without aborting the dashboard");
            var before = manager.waitingConfig();
            byte[] persisted = Files.readAllBytes(path);
            try { manager.selectMap("missing_" + id, true); throw new AssertionError("Missing map must reject selection"); }
            catch (IllegalArgumentException expectedFailure) {
                helper.assertTrue(manager.waitingConfig().equals(before), "Rejected switch must retain all waiting state");
                helper.assertTrue(java.util.Arrays.equals(persisted, Files.readAllBytes(path)), "Rejected switch must not persist a partial config");
            }
            try { manager.selectMap(other.id(), false); throw new AssertionError("Invalid effective config must reject selection"); }
            catch (IllegalArgumentException expectedFailure) {
                helper.assertTrue(manager.waitingConfig().equals(before), "Failed validation must retain waiting state");
                helper.assertTrue(java.util.Arrays.equals(persisted, Files.readAllBytes(path)), "Failed validation must not persist partial state");
            }
            manager.selectMap(id, true);
            helper.assertTrue(manager.waitingConfig().gameOverrides().equals(GameConfigOverrides.none()), "Map defaults choice must clear all overrides");
            helper.assertTrue(ConfigStore.loadWaitingConfig().equals(manager.waitingConfig()), "Only the final map and overrides may be persisted");
            manager.selectMap(other.id(), true);
            helper.assertTrue(manager.waitingConfig().mapId().equals(other.id()), "Discarding overrides must allow valid new map defaults");
        } finally {
            manager.configuration.waitingConfig = previous;
            if (existed) Files.write(path, originalFile); else Files.deleteIfExists(path);
            manager.maps().delete(id);
            manager.maps().delete(other.id());
        }
        helper.succeed();
    }
}

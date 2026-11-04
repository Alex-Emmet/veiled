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
    @GameTest public void compatibilityCacheTracksEffectiveRulesMapsAndRolePools(GameTestHelper helper) throws Exception {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var previous = manager.waitingConfig();
        var path = FabricLoader.getInstance().getConfigDir().resolve("veiled/waiting.json");
        boolean existed = Files.exists(path);
        byte[] original = existed ? Files.readAllBytes(path) : null;
        String id = "synergy_" + UUID.randomUUID().toString().replace("-", "");
        var origin = new PositionRegion(0, 80, 0, 0, 0, 1);
        var defaults = net.methanium.veiled.config.GameConfigBuilder.from(GameConfigs.standard());
        String interval = net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL.id();
        defaults.setRoleRule(interval, "0");
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
            new CircularPlayArea(0, 0, 3), new VerticalPlayBounds(70, 90), origin,
            List.of(new net.methanium.veiled.map.PlayerSlot(origin, origin)), List.of(origin), defaults.build(), 1, origin);
        defaults.setRoleRule(interval, "2");
        var other = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id + "_other", id, id + "_other",
            map.playArea(), map.verticalBounds(), origin, map.playerSlots(), map.executionPositions(), defaults.build(), 1, origin);
        manager.maps().save(map);
        manager.maps().save(other);
        var pool = java.util.Set.of("exorcist", "sage", "monk", "soldier", "chef", "washerwoman", "empath", "plaguebearer");
        var configuration = new net.methanium.veiled.game.role.RosterConfiguration(
            new net.methanium.veiled.game.role.RosterCounts(3, 0, 0, 1), pool);
        try {
            manager.configuration.waitingConfig = new WaitingConfig(null, previous.roster(), GameConfigOverrides.none());
            helper.assertFalse(hasExorcistWarning(manager.configuration.roleSynergyIssues(configuration, 4)),
                "Without a map, rule-dependent analysis must remain unresolved");
            manager.selectMap(id, true);
            var warnings = manager.configuration.roleSynergyIssues(configuration, 4);
            helper.assertTrue(hasExorcistWarning(warnings), "Initial-only infection cannot be suppressed after the first night");
            helper.assertTrue(warnings == manager.configuration.roleSynergyIssues(configuration, 4), "Repeated analysis must reuse cached findings");
            var beforeTimingEdit = manager.rosterSetupView();
            var beforeTimingSearch = manager.rosterPlanner.diagnostics();
            manager.setGameOverride(GameSettingKey.FREE_DAY_TICKS, "7m");
            helper.assertTrue(beforeTimingEdit == manager.rosterSetupView(), "Timer edits must reuse the roster setup view");
            helper.assertTrue(beforeTimingSearch.equals(manager.rosterPlanner.diagnostics()), "Timer edits must not query roster feasibility");
            long revision = manager.rosterSetupView().revision();
            manager.setGameOverride(interval, "2");
            helper.assertFalse(hasExorcistWarning(manager.configuration.roleSynergyIssues(configuration, 4)),
                "Changing an effective role rule must recompute warnings");
            helper.assertTrue(manager.rosterSetupView().revision() > revision, "Rule changes must refresh the roster setup view");
            manager.selectMap(id, true);
            helper.assertTrue(hasExorcistWarning(manager.configuration.roleSynergyIssues(configuration, 4)), "Clearing overrides must restore the warning");
            manager.selectMap(other.id(), true);
            helper.assertFalse(hasExorcistWarning(manager.configuration.roleSynergyIssues(configuration, 4)), "Map defaults must participate in the cache key");
            var changedPool = new java.util.HashSet<>(pool);
            changedPool.remove("plaguebearer");
            changedPool.add("general");
            var changed = new net.methanium.veiled.game.role.RosterConfiguration(configuration.publicCounts(), changedPool);
            helper.assertTrue(hasExorcistWarning(manager.configuration.roleSynergyIssues(changed, 4)), "Role-pool changes must not reuse previous findings");
        } finally {
            manager.configuration.waitingConfig = previous;
            if (existed) Files.write(path, original); else Files.deleteIfExists(path);
            manager.maps().delete(id);
            manager.maps().delete(other.id());
        }
        helper.succeed();
    }

    private static boolean hasExorcistWarning(List<net.methanium.veiled.game.role.synergy.RoleSynergyIssue> issues) {
        return issues.stream().anyMatch(issue -> issue.roleId().equals("exorcist"));
    }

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
            helper.assertTrue(setup == manager.matchSetupView(), "Unchanged requests must reuse the semantic setup revision");
            var selected = setup.selectedMap();
            var expected = manager.checkStart().issues().stream()
                .filter(issue -> !List.of("runtime", "roster", "players", "config", "mapId").contains(issue.path()))
                .map(WaitingConfigurationCoordinator::projectIssue).toList();
            helper.assertTrue(selected.issues().equals(expected), "Picker map issues must exactly match map-specific startup issues");
            helper.assertTrue(!selected.compatible(), "Unavailable map with missing acoustics must be incompatible");
            helper.assertTrue(setup.timingOverrideCount() == 1 && setup.overrideCount() == 1, "Projection must classify overrides");
            manager.setGameOverride("generalDayNumber", "3");
            helper.assertTrue(manager.matchSetupView().roleOverrideCount() == 1, "Projection must count role-specific overrides");
            manager.applyGameSettingChanges(List.of(
                new net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.Change("freeDayTicks", true, "")));
            helper.assertTrue(GameSettingKey.FREE_DAY_TICKS.overrideValue(manager.waitingConfig().gameOverrides()) == null
                && manager.matchSetupView().roleOverrideCount() == 1, "Section reset must retain role-specific overrides");
            var beforeBatch = manager.waitingConfig();
            byte[] beforeBatchFile = Files.readAllBytes(path);
            try {
                manager.applyGameSettingChanges(List.of(
                    new net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "6m30s"),
                    new net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.Change("voterTurnMinTicks", false, "99m")));
                throw new AssertionError("Invalid related settings must reject the whole batch");
            } catch (IllegalArgumentException expectedFailure) {
                helper.assertTrue(manager.waitingConfig().equals(beforeBatch), "Failed batch must not change memory");
                helper.assertTrue(java.util.Arrays.equals(beforeBatchFile, Files.readAllBytes(path)), "Failed batch must not change persisted settings");
            }
            manager.setGameOverride(GameSettingKey.VOTER_TURN_MIN_TICKS, "3s");
            var incompatible = manager.matchSetupView().maps().stream().filter(option -> option.id().equals(other.id())).findFirst().orElseThrow();
            helper.assertTrue(incompatible.issues().stream().anyMatch(issue -> issue.code().equals("game.config.invalid")),
                "Cross-map overrides must report invalid effective configuration without aborting the dashboard");
            var before = manager.waitingConfig();
            byte[] persisted = Files.readAllBytes(path);
            try { manager.selectMap("missing_" + id, true); throw new AssertionError("Missing map must reject selection"); }
            catch (VeiledOperationException expectedFailure) {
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

    @GameTest public void accessRequiresAdministratorInOperationalLobby(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var player = helper.makeMockServerPlayerInLevel();
        var identity = new net.minecraft.server.players.NameAndId(player.getGameProfile());
        var lobby = manager.worldHost.lobby();
        var originalPending = manager.startup.pendingMatchStart;
        var originalActive = manager.startup.activeMatch;
        try {
            MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
            helper.assertFalse(manager.canOpenLobbySetup(player), "Ordinary lobby players must not receive setup access");
            manager.server.getPlayerList().op(identity, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
            helper.assertTrue(manager.canOpenLobbySetup(player), "Operational lobby administrator must receive access");
            manager.startup.pendingMatchStart = new MatchStartupCoordinator.PendingMatchStart(net.methanium.veiled.game.MatchId.create());
            helper.assertFalse(manager.canOpenLobbySetup(player), "Pending preparation must revoke access even though state reports waiting");
            manager.startup.pendingMatchStart = originalPending;
            String id = "setup_access_" + UUID.randomUUID().toString().replace("-", "");
            var origin = lobby.position();
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                new CircularPlayArea(origin.x(), origin.z(), 3), origin,
                List.of(new net.methanium.veiled.map.PlayerSlot(origin, origin)), List.of(origin), GameConfigs.standard(), 1);
            var runtime = new net.methanium.veiled.map.RuntimeMap(map, id, lobby.level(), net.methanium.veiled.world.WorldPurpose.EDIT);
            manager.editorRuntimes.bind(player.getUUID(), runtime);
            manager.mapAdmin.create(player, id, id, map.playArea(), origin);
            helper.assertFalse(manager.canOpenLobbySetup(player), "An active editor session takes priority even in the lobby level");
            manager.mapAdmin.cancel(player);
            manager.editorRuntimes.remove(player.getUUID());
            var grid = new net.methanium.veiled.acoustic.AcousticGrid(0, 0, 0, 0, 0, 0);
            var rooms = new net.methanium.veiled.acoustic.NightRoomIndexBuilder(grid);
            rooms.step(1);
            var topology = new net.methanium.veiled.acoustic.AcousticTopology(grid, rooms.finish(), List.of(), List.of());
            var prepared = new net.methanium.veiled.world.PreparedMatchRuntime(runtime,
                new net.methanium.veiled.acoustic.AcousticRuntime(lobby.level(), topology),
                new net.methanium.veiled.position.RuntimePositionPlan(java.util.Map.of()));
            var counts = new net.methanium.veiled.game.role.RosterCounts(1, 0, 0, 0);
            var roster = new net.methanium.veiled.game.role.RosterConfiguration(counts, java.util.Set.of("soldier"));
            var session = manager.sessions.create(net.methanium.veiled.game.MatchId.create(), GameConfigs.standard(), roster,
                List.of(player.getUUID()), java.util.Set.of(player.getUUID()), java.util.Map.of(player.getUUID(), "SetupAdmin"),
                prepared, new net.methanium.veiled.game.role.RoleRoster(java.util.Map.of(), List.of(), counts),
                net.methanium.veiled.game.setup.MatchSetupPlan.empty(), 1);
            manager.startup.activeMatch = new MatchStartupCoordinator.ActiveMatch(session, prepared);
            helper.assertFalse(manager.canOpenLobbySetup(player), "An administrator in an active match must not receive setup access");
            manager.startup.activeMatch = originalActive;
            player.setServerLevel(helper.getLevel());
            if (helper.getLevel() != lobby.level()) helper.assertFalse(manager.canOpenLobbySetup(player), "Outside the lobby, setup must be unavailable");
        } finally {
            manager.startup.pendingMatchStart = originalPending;
            manager.startup.activeMatch = originalActive;
            manager.mapAdmin.cancel(player);
            manager.editorRuntimes.remove(player.getUUID());
            manager.server.getPlayerList().deop(identity); player.discard();
        }
        helper.succeed();
    }

    @GameTest public void participantIdentityAndStateChangesAdvanceSetupRevision(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var previous = manager.waitingConfig();
        try {
            manager.waitingRoster.setState(first, "SetupFirst", JoinState.EXPLICIT_YES);
            manager.waitingRoster.setState(second, "SetupSecond", JoinState.EXPLICIT_NO);
            var before = manager.matchSetupView();
            manager.waitingRoster.setState(first, "SetupFirst", JoinState.EXPLICIT_NO);
            manager.waitingRoster.setState(second, "SetupSecond", JoinState.EXPLICIT_YES);
            var after = manager.matchSetupView();
            helper.assertTrue(before.roster().playerCount() == after.roster().playerCount(), "Fixture must preserve participant count");
            helper.assertTrue(after.revision() > before.revision(), "Participant identity change must advance setup revision");
            helper.assertTrue(after.participants().stream().anyMatch(player -> player.playerId().equals(second) && player.included()),
                "Projection must contain the newly included offline participant");
            manager.waitingRoster.setState(second, "SetupSecond", JoinState.UNDECIDED);
            helper.assertTrue(manager.matchSetupView().roster().playerCount() == before.roster().playerCount() - 1,
                "Participant count change must refresh the projected roster");
        } finally {
            manager.configuration.waitingConfig = previous;
            manager.waitingRoster.setState(first, "SetupFirst", JoinState.UNDECIDED);
            manager.waitingRoster.setState(second, "SetupSecond", JoinState.UNDECIDED);
        }
        helper.succeed();
    }

    @GameTest public void onlyUntouchedPresetsAutomaticallyAdapt(GameTestHelper helper) throws Exception {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var previous = manager.waitingConfig();
        var path = FabricLoader.getInstance().getConfigDir().resolve("veiled/waiting.json");
        boolean existed = Files.exists(path);
        byte[] original = existed ? Files.readAllBytes(path) : null;
        try {
            manager.configuration.waitingConfig = new WaitingConfig(null, manager.rosterEditor.applyPreset("auto_standard", 5), GameConfigOverrides.none());
            manager.configuration.onParticipantCountChanged(5, 6);
            helper.assertTrue(manager.waitingConfig().roster().configuration().publicCounts().total() == 6, "Untouched preset must adapt to supported counts");
            helper.assertTrue(ConfigStore.loadWaitingConfig().roster().automaticallyAdapt(), "Automatic adaptation policy must persist");
            var supported = manager.waitingConfig();
            manager.configuration.onParticipantCountChanged(6, 2);
            helper.assertTrue(manager.waitingConfig().equals(supported), "Unsupported counts must retain the roster");
            manager.setRoleEnabled("washerwoman", false);
            var customized = manager.waitingConfig();
            helper.assertFalse(customized.roster().automaticallyAdapt(), "Manual customization must disable automatic adaptation");
            manager.configuration.onParticipantCountChanged(6, 7);
            helper.assertTrue(manager.waitingConfig().equals(customized), "Participant changes must not replace manual edits");
        } finally {
            manager.configuration.waitingConfig = previous;
            if (existed) Files.write(path, original); else Files.deleteIfExists(path);
        }
        helper.succeed();
    }
}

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
    @GameTest public void fullPresetCommitsOnceAndSessionReferenceUsesItsSnapshot(GameTestHelper helper) throws Exception {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var previous = manager.waitingConfig();
        var originalActive = manager.startup.activeMatch;
        var existingParticipants = manager.waitingPlayerStatuses();
        net.methanium.veiled.acoustic.AcousticRuntime acoustics = null;
        var path = FabricLoader.getInstance().getConfigDir().resolve("veiled/waiting.json");
        byte[] original = Files.exists(path) ? Files.readAllBytes(path) : null;
        var participants = java.util.stream.IntStream.range(0, 8).mapToObj(i -> UUID.randomUUID()).toList();
        String id = "preset_snapshot_" + UUID.randomUUID().toString().replace("-", "");
        var origin = new PositionRegion(0, 80, 0, 0, 0, 1);
        var slots = participants.stream().map(player -> new net.methanium.veiled.map.PlayerSlot(origin, origin)).toList();
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id, new CircularPlayArea(0, 0, 3),
            new VerticalPlayBounds(70, 90), origin, slots, List.of(origin), GameConfigs.standard(), 1, origin);
        manager.maps().save(map);
        try {
            for (var player : existingParticipants) manager.waitingRoster.setState(player.playerId(), player.name(), JoinState.EXPLICIT_NO);
            for (var player : participants) manager.waitingRoster.setState(player, "PresetProbe", JoinState.EXPLICIT_YES);
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(id, previous.roster(), GameConfigOverrides.none()));
            manager.applyPreset("auto_standard", 8);
            awaitStorage(manager);
            var first = manager.waitingConfig().roster().configuration();
            var overrides = net.methanium.veiled.config.GameConfigOverridesEditor.set(GameConfigOverrides.none(), GameSettingKey.FREE_DAY_TICKS, "7m");
            long before = manager.configuration.waitingConfigRevision();
            manager.configuration.applyMatchPreset(new net.methanium.veiled.config.MatchPreset("quick", "auto_accomplice_heavy", null, overrides));
            awaitStorage(manager);
            var snapshot = manager.waitingConfig();
            helper.assertTrue(manager.configuration.waitingConfigRevision() == before + 1, "A full preset must commit exactly once");
            helper.assertTrue(id.equals(snapshot.mapId()), "A null preset map must preserve the selected map");
            helper.assertFalse(first.equals(snapshot.roster().configuration()), "Fixture presets must differ");
            helper.assertTrue(snapshot.equals(ConfigStore.loadWaitingConfig()), "Full preset must persist atomically");
            manager.applyPreset("auto_standard", 8);
            awaitStorage(manager);
            helper.assertTrue(manager.waitingConfig().gameOverrides().equals(overrides), "Roster-only presets must preserve overrides");
            var roster = snapshot.roster().configuration();
            var effective = manager.configuration.resolveGameConfig(map, snapshot.gameOverrides());
            var runtime = new net.methanium.veiled.map.RuntimeMap(map, id, manager.worldHost.lobby().level(), net.methanium.veiled.world.WorldPurpose.MATCH);
            var grid = new net.methanium.veiled.acoustic.AcousticGrid(0, 0, 0, 0, 0, 0);
            var rooms = new net.methanium.veiled.acoustic.NightRoomIndexBuilder(grid);
            rooms.step(1);
            var topology = new net.methanium.veiled.acoustic.AcousticTopology(grid, rooms.finish(), List.of(), List.of());
            acoustics = new net.methanium.veiled.acoustic.AcousticRuntime(runtime.level(), topology);
            var prepared = new net.methanium.veiled.world.PreparedMatchRuntime(runtime,
                acoustics,
                new net.methanium.veiled.position.RuntimePositionPlan(java.util.Map.of()));
            var session = manager.sessions.create(net.methanium.veiled.game.MatchId.create(), effective, roster, participants,
                java.util.Set.of(), java.util.Map.of(), prepared,
                new net.methanium.veiled.game.role.RoleRoster(java.util.Map.of(), List.of(), roster.publicCounts()),
                net.methanium.veiled.game.setup.MatchSetupPlan.empty(), 1);
            manager.startup.activeMatch = new MatchStartupCoordinator.ActiveMatch(session, prepared);
            var reference = manager.configuration.bookReferenceView();
            helper.assertTrue(session.rosterConfiguration().equals(roster), "Session must retain the captured roster");
            helper.assertTrue(session.config().equals(effective), "Session must retain resolved preset settings");
            helper.assertTrue(reference.baseRoster().accomplices() == roster.publicCounts().accomplices(), "Book must use the session, not waiting roster");
            helper.assertTrue(java.util.Set.copyOf(reference.availableRoleIds()).equals(roster.possibleRoleIds()), "Book must use the captured possible-role set");
            var settings = net.methanium.veiled.network.PublicMatchSettingsProjector.project(session);
            helper.assertTrue(settings.matchId().equals(session.matchId().value()), "Settings must identify their match");
            helper.assertTrue(settings.entries().stream().anyMatch(entry -> entry.settingId().equals("freeDayTicks")
                && entry.effectiveValue().equals(GameSettingKey.FREE_DAY_TICKS.format(effective.freeDayTicks()))), "Letter must use effective session timing");
        } finally {
            manager.startup.activeMatch = originalActive;
            if (acoustics != null) acoustics.release();
            manager.configuration.replaceWaitingConfigForTest(previous);
            manager.configuration.markBookReferenceDirty();
            for (var player : participants) manager.waitingRoster.setState(player, "PresetProbe", JoinState.UNDECIDED);
            for (var player : existingParticipants) manager.waitingRoster.setState(player.playerId(), player.name(), player.state());
            if (original == null) Files.deleteIfExists(path); else Files.write(path, original);
            manager.maps().delete(id);
        }
        helper.succeed();
    }
    @GameTest public void lifecycleRetriesTheSameRevisionAfterOneRecipientsSendFails(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var first = ObserverTestMatch.player(manager, "LifecycleFirst");
        var second = ObserverTestMatch.player(manager, "LifecycleSecond");
        var sender = manager.packetSender;
        var previousMatch = manager.lifecycleMatchId();
        var firstAttempts = new java.util.concurrent.atomic.AtomicInteger();
        var received = new java.util.HashMap<UUID, net.methanium.veiled.network.payload.match.MatchLifecyclePayload>();
        manager.packetSender = (player, payload) -> {
            if (!(payload instanceof net.methanium.veiled.network.payload.match.MatchLifecyclePayload lifecycle)) return;
            if (player == first && firstAttempts.incrementAndGet() == 1) throw new IllegalStateException("Injected lifecycle send failure");
            received.put(player.getUUID(), lifecycle);
        };
        try {
            var matchId = UUID.randomUUID();
            manager.publishLifecycle(net.methanium.veiled.network.payload.match.MatchClientLifecycle.ACTIVE, matchId);
            helper.assertTrue(received.containsKey(second.getUUID()), "One failed recipient must not block another");
            helper.assertFalse(received.containsKey(first.getUUID()), "First send must fail");
            long revision = received.get(second.getUUID()).revision();
            var lastBroadcast = GameManager.class.getDeclaredField("lastLifecycleBroadcastTick");
            lastBroadcast.setAccessible(true);
            lastBroadcast.setLong(manager, Long.MIN_VALUE);
            manager.publishLifecycle(net.methanium.veiled.network.payload.match.MatchClientLifecycle.ACTIVE, matchId);
            helper.assertTrue(received.get(first.getUUID()).revision() == revision, "Retry must resend the authoritative revision");
            helper.assertTrue(received.get(second.getUUID()).revision() == revision, "Resending must not create a state change");
        } finally {
            manager.packetSender = sender;
            manager.publishLifecycle(net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING, previousMatch);
            server.getPlayerList().remove(first);
            server.getPlayerList().remove(second);
        }
        helper.succeed();
    }
    @GameTest public void commitsSurvivePublicationFailureAndSnapshotRevisionIsStable(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var previous = manager.waitingConfig();
        var sender = manager.packetSender;
        var path = FabricLoader.getInstance().getConfigDir().resolve("veiled/waiting.json");
        byte[] original = Files.exists(path) ? Files.readAllBytes(path) : null;
        var player = ObserverTestMatch.player(manager, "SetupRetry");
        server.getPlayerList().op(new net.minecraft.server.players.NameAndId(player.getGameProfile()),
            java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var delivered = new java.util.ArrayList<net.minecraft.network.protocol.common.custom.CustomPacketPayload>();
        manager.packetSender = (recipient, payload) -> {
            if (recipient == player && attempts.incrementAndGet() == 1) throw new IllegalStateException("Injected packet failure");
            delivered.add(payload);
        };
        try {
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, previous.roster(), GameConfigOverrides.none()));
            manager.applyPreset("auto_standard", 5);
            awaitStorage(manager);
            var expected = manager.waitingConfig();
            helper.assertTrue(attempts.get() == 0, "Configuration commits must not send packets");
            helper.assertTrue(expected.equals(ConfigStore.loadWaitingConfig()), "Committed memory and persistence must agree");
            var snapshot = manager.configuration.setupSnapshot(UUID.randomUUID());
            var repeated = manager.configuration.setupSnapshot(UUID.randomUUID());
            helper.assertTrue(snapshot.revision() == repeated.revision(), "Unchanged snapshots must retain their revision");
            manager.configuration.publishPendingConfiguration(server.getTickCount());
            helper.assertTrue(expected.equals(manager.waitingConfig()), "Publication failure must not revert a commit");
            helper.assertTrue(expected.equals(ConfigStore.loadWaitingConfig()), "Publication failure must not revert persistence");
            manager.configuration.publishPendingConfiguration(server.getTickCount() + 100);
            helper.assertTrue(attempts.get() > 1, "Publication failure must remain retryable");
            helper.assertTrue(delivered.stream().anyMatch(payload -> payload instanceof net.methanium.veiled.network.payload.setup.SetupSnapshotPayload complete
                && complete.revision() == snapshot.revision()), "Reconciliation must send the committed atomic snapshot");
            try {
                manager.startGame(player.getUUID(), snapshot.revision() - 1);
                throw new AssertionError("Stale setup revision was accepted");
            } catch (GameRuleException expectedFailure) { }
            var full = new net.methanium.veiled.config.MatchPreset("invalid", "auto_standard", "missing-map", GameConfigOverrides.none());
            try {
                manager.configuration.applyMatchPreset(full);
                throw new AssertionError("Invalid full preset was committed");
            } catch (IllegalArgumentException | IllegalStateException expectedFailure) { }
            helper.assertTrue(expected.equals(manager.waitingConfig()), "Invalid full presets must leave the entire config unchanged");
        } finally {
            manager.packetSender = sender;
            manager.configuration.replaceWaitingConfigForTest(previous);
            if (original == null) Files.deleteIfExists(path); else Files.write(path, original);
            server.getPlayerList().remove(player);
        }
        helper.succeed();
    }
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
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, previous.roster(), GameConfigOverrides.none()));
            helper.assertFalse(hasExorcistWarning(manager.configuration.roleSynergyIssues(configuration, 4)),
                "Without a map, rule-dependent analysis must remain unresolved");
            manager.selectMap(id, true);
            awaitStorage(manager);
            var warnings = manager.configuration.roleSynergyIssues(configuration, 4);
            helper.assertTrue(hasExorcistWarning(warnings), "Initial-only infection cannot be suppressed after the first night");
            helper.assertTrue(warnings == manager.configuration.roleSynergyIssues(configuration, 4), "Repeated analysis must reuse cached findings");
            var beforeTimingEdit = manager.rosterSetupView();
            var beforeTimingSearch = manager.rosterPlanner.diagnostics();
            manager.setGameOverride(GameSettingKey.FREE_DAY_TICKS, "7m");
            awaitStorage(manager);
            helper.assertTrue(beforeTimingEdit == manager.rosterSetupView(), "Timer edits must reuse the roster setup view");
            helper.assertTrue(beforeTimingSearch.equals(manager.rosterPlanner.diagnostics()), "Timer edits must not query roster feasibility");
            long revision = manager.rosterSetupView().revision();
            manager.setGameOverride(interval, "2");
            awaitStorage(manager);
            helper.assertFalse(hasExorcistWarning(manager.configuration.roleSynergyIssues(configuration, 4)),
                "Changing an effective role rule must recompute warnings");
            helper.assertTrue(manager.rosterSetupView().revision() > revision, "Rule changes must refresh the roster setup view");
            manager.selectMap(id, true);
            awaitStorage(manager);
            helper.assertTrue(hasExorcistWarning(manager.configuration.roleSynergyIssues(configuration, 4)), "Clearing overrides must restore the warning");
            manager.selectMap(other.id(), true);
            awaitStorage(manager);
            helper.assertFalse(hasExorcistWarning(manager.configuration.roleSynergyIssues(configuration, 4)), "Map defaults must participate in the cache key");
            var changedPool = new java.util.HashSet<>(pool);
            changedPool.remove("plaguebearer");
            changedPool.add("general");
            var changed = new net.methanium.veiled.game.role.RosterConfiguration(configuration.publicCounts(), changedPool);
            helper.assertTrue(hasExorcistWarning(manager.configuration.roleSynergyIssues(changed, 4)), "Role-pool changes must not reuse previous findings");
        } finally {
            manager.configuration.replaceWaitingConfigForTest(previous);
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
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(id, previous.roster(), GameConfigOverrides.none()));
            manager.setGameOverride(GameSettingKey.FREE_DAY_TICKS, "7m");
            awaitStorage(manager);
            manager.selectMap(id, false);
            awaitStorage(manager);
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
            awaitStorage(manager);
            helper.assertTrue(manager.matchSetupView().roleOverrideCount() == 1, "Projection must count role-specific overrides");
            manager.applyGameSettingChanges(List.of(
                new net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.Change("freeDayTicks", true, "")));
            awaitStorage(manager);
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
            awaitStorage(manager);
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
            awaitStorage(manager);
            helper.assertTrue(manager.waitingConfig().gameOverrides().equals(GameConfigOverrides.none()), "Map defaults choice must clear all overrides");
            helper.assertTrue(ConfigStore.loadWaitingConfig().equals(manager.waitingConfig()), "Only the final map and overrides may be persisted");
            manager.selectMap(other.id(), true);
            awaitStorage(manager);
            helper.assertTrue(manager.waitingConfig().mapId().equals(other.id()), "Discarding overrides must allow valid new map defaults");
        } finally {
            manager.configuration.replaceWaitingConfigForTest(previous);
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
            manager.configuration.replaceWaitingConfigForTest(previous);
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
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, manager.rosterEditor.applyPreset("auto_standard", 5), GameConfigOverrides.none()));
            manager.configuration.onParticipantCountChanged(5, 6);
            awaitStorage(manager);
            helper.assertTrue(manager.waitingConfig().roster().configuration().publicCounts().total() == 6, "Untouched preset must adapt to supported counts");
            helper.assertTrue(ConfigStore.loadWaitingConfig().roster().automaticallyAdapt(), "Automatic adaptation policy must persist");
            var supported = manager.waitingConfig();
            manager.configuration.onParticipantCountChanged(6, 2);
            helper.assertTrue(manager.waitingConfig().equals(supported), "Unsupported counts must retain the roster");
            manager.setRoleEnabled("washerwoman", false);
            awaitStorage(manager);
            var customized = manager.waitingConfig();
            helper.assertFalse(customized.roster().automaticallyAdapt(), "Manual customization must disable automatic adaptation");
            manager.configuration.onParticipantCountChanged(6, 7);
            helper.assertTrue(manager.waitingConfig().equals(customized), "Participant changes must not replace manual edits");
        } finally {
            manager.configuration.replaceWaitingConfigForTest(previous);
            if (existed) Files.write(path, original); else Files.deleteIfExists(path);
        }
        helper.succeed();
    }

    private static void awaitStorage(GameManager manager) {
        manager.server.managedBlock(() -> {
            manager.configuration.tickPersistence();
            if (manager.hostedMaps != null) manager.hostedMaps.tickPersistence();
            return !manager.configuration.saving() && (manager.hostedMaps == null || !manager.hostedMaps.blocked());
        });
    }
}

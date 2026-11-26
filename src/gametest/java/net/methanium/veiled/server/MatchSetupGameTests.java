package net.methanium.veiled.server;

import net.methanium.veiled.connection.JoinState;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.setup.*;

import net.methanium.veiled.server.presentation.*;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.config.model.GameConfigOverridesEditor;
import net.methanium.veiled.config.model.WaitingRosterConfig;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.network.view.setup.room.MatchSetupIssueView;
import net.minecraft.gametest.framework.GameTestHelper;

public final class MatchSetupGameTests {
    @GameTest public void fullPresetCommitsOnceAndSessionReferenceUsesItsSnapshot(GameTestHelper helper) throws Exception {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var previous = manager.configuration().waitingConfig();
        var originalActive = manager.matchRuntime.active();
        var existingParticipants = manager.connections().waitingPlayerStatuses();
        net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime acoustics = null;
        var saved = SetupPersistenceTestFixture.WaitingSnapshot.capture(manager);
        var participants = java.util.stream.IntStream.range(0, 8).mapToObj(i -> UUID.randomUUID()).toList();
        String id = "preset_snapshot_" + UUID.randomUUID().toString().replace("-", "");
        var map = SetupPersistenceTestFixture.publishMap(manager, id, id, participants.size(), GameConfigs.standard());
        try {
            for (var player : existingParticipants) manager.waitingRoster.setState(player.playerId(), player.name(), JoinState.EXPLICIT_NO);
            for (var player : participants) manager.waitingRoster.setState(player, "PresetProbe", JoinState.EXPLICIT_YES);
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(id, previous.roster(), GameConfigOverrides.none()));
            manager.configuration().applyPreset("auto_standard", 8);
            awaitStorage(manager);
            var first = manager.configuration().waitingConfig().roster().configuration();
            var overrides = net.methanium.veiled.config.model.GameConfigOverridesEditor.set(GameConfigOverrides.none(), GameSettingKey.FREE_DAY_TICKS, "7m");
            long before = manager.configuration.waitingConfigRevision();
            manager.configuration.applyMatchPreset(new net.methanium.veiled.config.presets.MatchPreset("quick", "auto_accomplice_heavy", null, overrides));
            awaitStorage(manager);
            var snapshot = manager.configuration().waitingConfig();
            helper.assertTrue(manager.configuration.waitingConfigRevision() == before + 1, "A full preset must commit exactly once");
            helper.assertTrue(id.equals(snapshot.mapId()), "A null preset map must preserve the selected map");
            helper.assertFalse(first.equals(snapshot.roster().configuration()), "Fixture presets must differ");
            helper.assertTrue(snapshot.equals(SetupPersistenceTestFixture.persistedWaiting()), "Full preset must persist atomically");
            manager.configuration().applyPreset("auto_standard", 8);
            awaitStorage(manager);
            helper.assertTrue(manager.configuration().waitingConfig().gameOverrides().equals(overrides), "Roster-only presets must preserve overrides");
            var roster = snapshot.roster().configuration();
            var effective = manager.configuration.resolveGameConfig(map, snapshot.gameOverrides());
            var runtime = new net.methanium.veiled.map.runtime.RuntimeMap(map, id, manager.worldHost.lobby().level(), net.methanium.veiled.infrastructure.world.WorldPurpose.MATCH);
            var topology = net.methanium.veiled.game.session.state.AcousticSessionFixture.emptyTopology();
            acoustics = new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime(runtime.level(), topology);
            var prepared = new net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime(runtime,
                acoustics,
                new net.methanium.veiled.position.RuntimePositionPlan(java.util.Map.of()));
            var session = manager.sessions.create(net.methanium.veiled.game.session.state.MatchId.create(), effective, roster, participants,
                java.util.Set.of(), java.util.Map.of(), prepared,
                new net.methanium.veiled.game.content.role.roster.model.RoleRoster(java.util.Map.of(), List.of(), roster.publicCounts()),
                net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 1);
            manager.matchRuntime.replaceForFixture(new net.methanium.veiled.server.lifecycle.ActiveMatch(session, prepared));
            var reference = manager.configuration.bookReferenceView();
            helper.assertTrue(session.rosterConfiguration().equals(roster), "Session must retain the captured roster");
            helper.assertTrue(session.config().equals(effective), "Session must retain resolved preset settings");
            helper.assertTrue(reference.baseRoster().accomplices() == roster.publicCounts().accomplices(), "Book must use the session, not waiting roster");
            helper.assertTrue(java.util.Set.copyOf(reference.availableRoleIds()).equals(roster.possibleRoleIds()), "Book must use the captured possible-role set");
            var settings = net.methanium.veiled.network.projection.reference.PublicMatchSettingsProjector.project(session);
            helper.assertTrue(settings.matchId().equals(session.matchId().value()), "Settings must identify their match");
            helper.assertTrue(settings.entries().stream().anyMatch(entry -> entry.settingId().equals("freeDayTicks")
                && entry.effectiveValue().equals(GameSettingKey.FREE_DAY_TICKS.format(effective.freeDayTicks()))), "Letter must use effective session timing");
        } finally {
            manager.matchRuntime.replaceForFixture(originalActive);
            if (acoustics != null) acoustics.release();
            saved.restore(manager);
            manager.configuration.markBookReferenceDirty();
            for (var player : participants) manager.waitingRoster.setState(player, "PresetProbe", JoinState.UNDECIDED);
            for (var player : existingParticipants) manager.waitingRoster.setState(player.playerId(), player.name(), player.state());
            manager.maps().delete(id);
        }
        helper.succeed();
    }
    @GameTest public void lifecycleRetriesTheSameRevisionAfterOneRecipientsSendFails(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var first = ObserverTestMatch.player(manager, "LifecycleFirst");
        var second = ObserverTestMatch.player(manager, "LifecycleSecond");
        var sender = manager.packetSender.get();
        var previousMatch = manager.lifecycle().matchId();
        var firstAttempts = new java.util.concurrent.atomic.AtomicInteger();
        var received = new java.util.HashMap<UUID, net.methanium.veiled.network.payload.match.MatchLifecyclePayload>();
        manager.packetSender.set((player, payload) -> {
            if (!(payload instanceof net.methanium.veiled.network.payload.match.MatchLifecyclePayload lifecycle)) return;
            if (player == first && firstAttempts.incrementAndGet() == 1) throw new IllegalStateException("Injected lifecycle send failure");
            received.put(player.getUUID(), lifecycle);
        });
        try {
            var matchId = UUID.randomUUID();
            manager.lifecycle().publish(net.methanium.veiled.network.payload.match.MatchClientLifecycle.ACTIVE, matchId);
            helper.assertTrue(received.containsKey(second.getUUID()), "One failed recipient must not block another");
            helper.assertFalse(received.containsKey(first.getUUID()), "First send must fail");
            long revision = received.get(second.getUUID()).revision();
            var lastBroadcast = MatchClientLifecyclePublisher.class.getDeclaredField("lastLifecycleBroadcastTick");
            lastBroadcast.setAccessible(true);
            lastBroadcast.setLong(manager.lifecycle(), Long.MIN_VALUE);
            manager.lifecycle().publish(net.methanium.veiled.network.payload.match.MatchClientLifecycle.ACTIVE, matchId);
            helper.assertTrue(received.get(first.getUUID()).revision() == revision, "Retry must resend the authoritative revision");
            helper.assertTrue(received.get(second.getUUID()).revision() == revision, "Resending must not create a state change");
        } finally {
            manager.packetSender.set(sender);
            manager.lifecycle().publish(net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING, previousMatch);
            server.getPlayerList().remove(first);
            server.getPlayerList().remove(second);
        }
        helper.succeed();
    }
    @GameTest public void commitsSurvivePublicationFailureAndSnapshotRevisionIsStable(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var previous = manager.configuration().waitingConfig();
        var sender = manager.packetSender.get();
        var saved = SetupPersistenceTestFixture.WaitingSnapshot.capture(manager);
        var player = ObserverTestMatch.player(manager, "SetupRetry");
        manager.scenes().enterLobby(player);
        server.getPlayerList().op(new net.minecraft.server.players.NameAndId(player.getGameProfile()),
            java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var delivered = new java.util.ArrayList<net.minecraft.network.protocol.common.custom.CustomPacketPayload>();
        manager.packetSender.set((recipient, payload) -> {
            if (recipient == player && attempts.incrementAndGet() == 1) throw new IllegalStateException("Injected packet failure");
            delivered.add(payload);
        });
        try {
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, previous.roster(), GameConfigOverrides.none()));
            manager.configuration().applyPreset("auto_standard", 5);
            awaitStorage(manager);
            var expected = manager.configuration().waitingConfig();
            helper.assertTrue(attempts.get() == 0, "Configuration commits must not send packets");
            helper.assertTrue(expected.equals(SetupPersistenceTestFixture.persistedWaiting()), "Committed memory and persistence must agree");
            var snapshot = manager.configuration.setupSnapshot(UUID.randomUUID());
            var repeated = manager.configuration.setupSnapshot(UUID.randomUUID());
            helper.assertTrue(snapshot.revision() == repeated.revision(), "Unchanged snapshots must retain their revision");
            manager.configuration.publishPendingConfiguration(server.getTickCount());
            helper.assertTrue(expected.equals(manager.configuration().waitingConfig()), "Publication failure must not revert a commit");
            helper.assertTrue(expected.equals(SetupPersistenceTestFixture.persistedWaiting()), "Publication failure must not revert persistence");
            manager.configuration.publishPendingConfiguration(server.getTickCount() + 100);
            helper.assertTrue(attempts.get() > 1, "Publication failure must remain retryable");
            helper.assertTrue(delivered.stream().anyMatch(payload -> payload instanceof net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload complete
                && complete.revision() == snapshot.revision()), "Reconciliation must send the committed atomic snapshot");
            try {
                manager.startup().startGame(player.getUUID(), snapshot.revision() - 1);
                throw new AssertionError("Stale setup revision was accepted");
            } catch (GameRuleException expectedFailure) { }
            var full = new net.methanium.veiled.config.presets.MatchPreset("invalid", "auto_standard", "missing-map", GameConfigOverrides.none());
            try {
                manager.configuration.applyMatchPreset(full);
                throw new AssertionError("Invalid full preset was committed");
            } catch (net.methanium.veiled.server.runtime.VeiledOperationException expectedFailure) {
                helper.assertTrue(expectedFailure.translationKey().orElse("").equals("error.veiled.map.unknown_id"),
                    "Invalid preset must report the missing map");
            } catch (IllegalArgumentException | IllegalStateException expectedFailure) {
                // The current waiting roster can reject the preset before map validation.
            }
            helper.assertTrue(expected.equals(manager.configuration().waitingConfig()), "Invalid full presets must leave the entire config unchanged");
        } finally {
            manager.packetSender.set(sender);
            saved.restore(manager);
            server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(player.getGameProfile()));
            manager.scenes().leave(player);
            server.getPlayerList().remove(player);
        }
        helper.succeed();
    }
    @GameTest(environment = "veiled-gametest:isolated_setup_synergy", maxTicks = 50000)
    public void compatibilityCacheTracksEffectiveRulesMapsAndRolePools(GameTestHelper helper) throws Exception {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var saved = SetupPersistenceTestFixture.WaitingSnapshot.capture(manager);
        String id = "synergy_" + UUID.randomUUID().toString().replace("-", "");
        var defaults = net.methanium.veiled.config.model.GameConfigBuilder.from(GameConfigs.standard());
        String interval = net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL.id();
        defaults.setRoleRule(interval, "0");
        var map = SetupPersistenceTestFixture.publishMap(manager, id, id, 1, defaults.build());
        defaults.setRoleRule(interval, "2");
        var other = SetupPersistenceTestFixture.publishMap(manager, id + "_other", id, 1, defaults.build());
        var pool = java.util.Set.of("exorcist", "sage", "monk", "soldier", "chef", "washerwoman", "empath", "plaguebearer");
        var configuration = new RosterConfiguration(
            new net.methanium.veiled.game.content.role.roster.model.RosterCounts(3, 0, 0, 1), pool);
        var roster = new WaitingRosterConfig(configuration, null);
        var existing = manager.connections().waitingPlayerStatuses();
        var participants = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var untimed = new WaitingConfig(id, roster, GameConfigOverrides.none());
        var timingOverride = GameConfigOverridesEditor.set(GameConfigOverrides.none(), GameSettingKey.FREE_DAY_TICKS, "7m");
        var timed = untimed.withGameOverrides(timingOverride);
        var ruleOverride = net.methanium.veiled.config.settings.GameSettingCatalog.require(interval).setOverride(timingOverride, "2");
        var test = CompletableFuture.completedFuture((Void) null).thenCompose(ignored -> {
            for (var player : existing) manager.waitingRoster.setState(player.playerId(), player.name(), JoinState.EXPLICIT_NO);
            for (var player : participants) manager.waitingRoster.setState(player, "SynergyProbe", JoinState.EXPLICIT_YES);
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, roster, GameConfigOverrides.none()));
            return manager.configuration.waitingPublicRoster().completion();
        }).thenComposeAsync(unselected -> {
            helper.assertFalse(hasExorcistWarning(unselected.synergy()),
                "Without a map, rule-dependent analysis must remain unresolved");
            return commitAndPrepare(manager, untimed);
        }, manager.server).thenComposeAsync(initial -> {
            helper.assertTrue(hasExorcistWarning(initial.synergy()),
                "Initial-only infection cannot be suppressed after the first night");
            helper.assertTrue(initial == manager.configuration.waitingPublicRoster().ready(),
                "Repeated analysis must reuse cached findings");
            var beforeTimingEdit = manager.configuration.rosterSetupView();
            var beforeTimingSearch = manager.rosterPlanner.diagnostics();
            return commitAndPrepare(manager, timed).thenApplyAsync(timingEdit -> {
                helper.assertTrue(initial == timingEdit, "Timer edits must reuse the prepared roster");
                helper.assertTrue(beforeTimingEdit == manager.configuration.rosterSetupView(), "Timer edits must reuse the roster setup view");
                helper.assertTrue(beforeTimingSearch.equals(manager.rosterPlanner.diagnostics()), "Timer edits must not query roster feasibility");
                return beforeTimingEdit.revision();
            }, manager.server);
        }, manager.server).thenComposeAsync(revision ->
            commitAndPrepare(manager, timed.withGameOverrides(ruleOverride)).thenAcceptAsync(ruleEdit -> {
                helper.assertFalse(hasExorcistWarning(ruleEdit.synergy()), "Changing an effective role rule must recompute warnings");
                helper.assertTrue(manager.configuration.rosterSetupView().revision() > revision, "Rule changes must refresh the roster setup view");
            }, manager.server), manager.server
        ).thenComposeAsync(ignored -> commitAndPrepare(manager, untimed), manager.server).thenComposeAsync(cleared -> {
            helper.assertTrue(hasExorcistWarning(cleared.synergy()), "Clearing overrides must restore the warning");
            return commitAndPrepare(manager, new WaitingConfig(other.id(), roster, GameConfigOverrides.none()));
        }, manager.server).thenComposeAsync(otherMap -> {
            helper.assertFalse(hasExorcistWarning(otherMap.synergy()), "Map defaults must participate in the cache key");
            var changedPool = new java.util.HashSet<>(pool);
            changedPool.remove("plaguebearer");
            changedPool.add("general");
            var changed = new RosterConfiguration(configuration.publicCounts(), changedPool);
            return commitAndPrepare(manager, new WaitingConfig(other.id(), new WaitingRosterConfig(changed, null),
                GameConfigOverrides.none()));
        }, manager.server).thenAcceptAsync(poolEdit -> helper.assertTrue(hasExorcistWarning(poolEdit.synergy()),
            "Role-pool changes must not reuse previous findings"), manager.server);
        SetupApplicationGameTests.finish(helper, manager, test, saved, () -> {
            for (var player : participants) manager.waitingRoster.setState(player, "SynergyProbe", JoinState.UNDECIDED);
            for (var player : existing) manager.waitingRoster.setState(player.playerId(), player.name(), player.state());
            manager.maps().delete(map.id());
            manager.maps().delete(other.id());
        });
    }

    private static CompletableFuture<PublicRosterPreparation.Ready> commitAndPrepare(GameManager manager, WaitingConfig candidate) {
        return manager.configuration.commitWaitingConfig(candidate)
            .thenComposeAsync(ignored -> manager.configuration.waitingPublicRoster().completion(), manager.server);
    }

    private static boolean hasExorcistWarning(List<net.methanium.veiled.game.content.role.synergy.RoleSynergyIssue> issues) {
        return issues.stream().anyMatch(issue -> issue.roleId().equals("exorcist"));
    }

    @GameTest public void projectionMatchesPreflightAndMapSwitchPersistsAtomically(GameTestHelper helper) throws Exception {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var previous = manager.configuration().waitingConfig();
        String id = "setup_" + UUID.randomUUID().toString().replace("-", "");
        var path = SetupPersistenceTestFixture.waitingPath();
        var saved = SetupPersistenceTestFixture.WaitingSnapshot.capture(manager);
        SetupPersistenceTestFixture.publishMap(manager, id, "Setup test", 1, GameConfigs.standard());
        var defaults = net.methanium.veiled.config.model.GameConfigBuilder.from(GameConfigs.standard());
        defaults.voterTurnMinTicks = 10;
        defaults.voterTurnMaxTicks = 20;
        var other = SetupPersistenceTestFixture.publishMap(manager, id + "_other", "Other setup test", 1, defaults.build());
        try {
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(id, previous.roster(), GameConfigOverrides.none()));
            manager.configuration().setGameOverride(GameSettingKey.FREE_DAY_TICKS, "7m");
            awaitStorage(manager);
            manager.configuration().selectMap(id, false);
            awaitStorage(manager);
            helper.assertTrue(GameSettingKey.FREE_DAY_TICKS.overrideValue(manager.configuration().waitingConfig().gameOverrides()) != null,
                "Map switch must retain overrides when requested");
            helper.assertTrue(SetupPersistenceTestFixture.persistedWaiting().equals(manager.configuration().waitingConfig()), "Persisted config must match final selection");
            var setup = manager.configuration().matchSetupView();
            helper.assertTrue(setup == manager.configuration().matchSetupView(), "Unchanged requests must reuse the semantic setup revision");
            var selected = setup.selectedMap();
            var expected = manager.startup().checkStart().issues().stream()
                .filter(issue -> !List.of("runtime", "roster", "players", "config", "mapId").contains(issue.path()))
                .map(SetupProjectionBuilder::projectIssue).toList();
            helper.assertTrue(selected.issues().equals(expected), "Picker map issues must exactly match map-specific startup issues");
            helper.assertTrue(!selected.compatible() && selected.issues().stream().anyMatch(issue -> issue.code().equals("map.world.unavailable")),
                "A publication without its match artifacts must be incompatible");
            helper.assertTrue(setup.timingOverrideCount() == 1 && setup.overrideCount() == 1, "Projection must classify overrides");
            manager.configuration().setGameOverride("generalDayNumber", "3");
            awaitStorage(manager);
            helper.assertTrue(manager.configuration().matchSetupView().roleOverrideCount() == 1, "Projection must count role-specific overrides");
            manager.configuration().applyGameSettingChanges(List.of(
                new net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload.Change("freeDayTicks", true, "")));
            awaitStorage(manager);
            helper.assertTrue(GameSettingKey.FREE_DAY_TICKS.overrideValue(manager.configuration().waitingConfig().gameOverrides()) == null
                && manager.configuration().matchSetupView().roleOverrideCount() == 1, "Section reset must retain role-specific overrides");
            var beforeBatch = manager.configuration().waitingConfig();
            byte[] beforeBatchFile = Files.readAllBytes(path);
            try {
                manager.configuration().applyGameSettingChanges(List.of(
                    new net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "6m30s"),
                    new net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload.Change("voterTurnMinTicks", false, "99m")));
                throw new AssertionError("Invalid related settings must reject the whole batch");
            } catch (IllegalArgumentException expectedFailure) {
                helper.assertTrue(manager.configuration().waitingConfig().equals(beforeBatch), "Failed batch must not change memory");
                helper.assertTrue(java.util.Arrays.equals(beforeBatchFile, Files.readAllBytes(path)), "Failed batch must not change persisted settings");
            }
            manager.configuration().setGameOverride(GameSettingKey.VOTER_TURN_MIN_TICKS, "3s");
            awaitStorage(manager);
            var incompatible = manager.configuration().matchSetupView().maps().stream().filter(option -> option.id().equals(other.id())).findFirst().orElseThrow();
            helper.assertTrue(incompatible.issues().stream().anyMatch(issue -> issue.code().equals("game.config.invalid")),
                "Cross-map overrides must report invalid effective configuration without aborting the dashboard");
            var before = manager.configuration().waitingConfig();
            byte[] persisted = Files.readAllBytes(path);
            try { manager.configuration().selectMap("missing_" + id, true); throw new AssertionError("Missing map must reject selection"); }
            catch (VeiledOperationException expectedFailure) {
                helper.assertTrue(manager.configuration().waitingConfig().equals(before), "Rejected switch must retain all waiting state");
                helper.assertTrue(java.util.Arrays.equals(persisted, Files.readAllBytes(path)), "Rejected switch must not persist a partial config");
            }
            try { manager.configuration().selectMap(other.id(), false); throw new AssertionError("Invalid effective config must reject selection"); }
            catch (IllegalArgumentException expectedFailure) {
                helper.assertTrue(manager.configuration().waitingConfig().equals(before), "Failed validation must retain waiting state");
                helper.assertTrue(java.util.Arrays.equals(persisted, Files.readAllBytes(path)), "Failed validation must not persist partial state");
            }
            manager.configuration().selectMap(id, true);
            awaitStorage(manager);
            helper.assertTrue(manager.configuration().waitingConfig().gameOverrides().equals(GameConfigOverrides.none()), "Map defaults choice must clear all overrides");
            helper.assertTrue(SetupPersistenceTestFixture.persistedWaiting().equals(manager.configuration().waitingConfig()), "Only the final map and overrides may be persisted");
            manager.configuration().selectMap(other.id(), true);
            awaitStorage(manager);
            helper.assertTrue(manager.configuration().waitingConfig().mapId().equals(other.id()), "Discarding overrides must allow valid new map defaults");
        } finally {
            saved.restoreAndDeleteMaps(manager, id, other.id());
        }
        helper.succeed();
    }

    @GameTest public void accessRequiresAdministratorInOperationalLobby(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var player = ObserverTestMatch.player(manager, "SetupAccess");
        var identity = new net.minecraft.server.players.NameAndId(player.getGameProfile());
        var lobby = manager.worldHost.lobby();
        var originalPending = manager.matchRuntime.pending();
        var originalActive = manager.matchRuntime.active();
        try {
            MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
            manager.server.getPlayerList().op(identity, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
            helper.assertFalse(manager.setupAccess().canOpenLobbySetup(player), "Physical presence alone must not grant setup access");
            manager.server.getPlayerList().deop(identity);
            manager.scenes().enterLobby(player);
            helper.assertFalse(manager.setupAccess().canOpenLobbySetup(player), "Ordinary waiting players must not receive setup access");
            manager.server.getPlayerList().op(identity, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
            helper.assertTrue(manager.setupAccess().canOpenLobbySetup(player), "Operational lobby administrator must receive access");
            helper.assertTrue(manager.roomPresence().view(player).lobbyStatus().orElseThrow().administration().isPresent(),
                "Administrators must receive their lobby status details");
            manager.server.getPlayerList().deop(identity);
            helper.assertTrue(manager.roomPresence().view(player).lobbyStatus().orElseThrow().administration().isEmpty(),
                "Revoking permission must remove administrative details from the next view");
            manager.server.getPlayerList().op(identity, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
            manager.matchRuntime.replacePendingForFixture(new MatchStartupCoordinator.PendingMatchStart(net.methanium.veiled.game.session.state.MatchId.create()));
            helper.assertFalse(manager.setupAccess().canOpenLobbySetup(player), "Pending preparation must revoke access even though state reports waiting");
            manager.matchRuntime.replacePendingForFixture(originalPending);
            String id = "setup_access_" + UUID.randomUUID().toString().replace("-", "");
            var origin = lobby.position();
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                new CircularPlayArea(origin.x(), origin.z(), 3), origin,
                List.of(new net.methanium.veiled.map.model.position.PlayerSlot(origin, origin)), List.of(origin), GameConfigs.standard(), 1);
            var runtime = new net.methanium.veiled.map.runtime.RuntimeMap(map, id, lobby.level(), net.methanium.veiled.infrastructure.world.WorldPurpose.EDIT);
            manager.editorRuntimes.bind(player.getUUID(), runtime);
            manager.mapAdmin.create(player, id, id, map.playArea(), origin);
            helper.assertFalse(manager.setupAccess().canOpenLobbySetup(player), "An active editor session takes priority even in the lobby level");
            manager.mapAdmin.cancel(player);
            manager.editorRuntimes.remove(player.getUUID());
            var topology = net.methanium.veiled.game.session.state.AcousticSessionFixture.emptyTopology();
            var prepared = new net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime(runtime,
                new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime(lobby.level(), topology),
                new net.methanium.veiled.position.RuntimePositionPlan(java.util.Map.of()));
            var counts = new net.methanium.veiled.game.content.role.roster.model.RosterCounts(1, 0, 0, 0);
            var roster = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(counts, java.util.Set.of("soldier"));
            var session = manager.sessions.create(net.methanium.veiled.game.session.state.MatchId.create(), GameConfigs.standard(), roster,
                List.of(player.getUUID()), java.util.Set.of(player.getUUID()), java.util.Map.of(player.getUUID(), "SetupAdmin"),
                prepared, new net.methanium.veiled.game.content.role.roster.model.RoleRoster(java.util.Map.of(), List.of(), counts),
                net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 1);
            manager.matchRuntime.replaceForFixture(new net.methanium.veiled.server.lifecycle.ActiveMatch(session, prepared));
            helper.assertFalse(manager.setupAccess().canOpenLobbySetup(player), "An administrator in an active match must not receive setup access");
            manager.matchRuntime.replaceForFixture(originalActive);
            manager.scenes().leave(player);
            helper.assertFalse(manager.setupAccess().canOpenLobbySetup(player), "Leaving the waiting scene must revoke setup access");
        } finally {
            manager.matchRuntime.replacePendingForFixture(originalPending);
            manager.matchRuntime.replaceForFixture(originalActive);
            manager.mapAdmin.cancel(player);
            manager.editorRuntimes.remove(player.getUUID());
            manager.server.getPlayerList().deop(identity);
            manager.server.getPlayerList().remove(player);
        }
        helper.succeed();
    }

    @GameTest public void participantIdentityAndStateChangesAdvanceSetupRevision(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var previous = manager.configuration().waitingConfig();
        try {
            manager.waitingRoster.setState(first, "SetupFirst", JoinState.EXPLICIT_YES);
            manager.waitingRoster.setState(second, "SetupSecond", JoinState.EXPLICIT_NO);
            var before = manager.configuration().matchSetupView();
            manager.waitingRoster.setState(first, "SetupFirst", JoinState.EXPLICIT_NO);
            manager.waitingRoster.setState(second, "SetupSecond", JoinState.EXPLICIT_YES);
            var after = manager.configuration().matchSetupView();
            helper.assertTrue(before.roster().playerCount() == after.roster().playerCount(), "Fixture must preserve participant count");
            helper.assertTrue(after.revision() > before.revision(), "Participant identity change must advance setup revision");
            helper.assertTrue(after.participants().stream().anyMatch(player -> player.playerId().equals(second) && player.included()),
                "Projection must contain the newly included offline participant");
            manager.waitingRoster.setState(second, "SetupSecond", JoinState.UNDECIDED);
            helper.assertTrue(manager.configuration().matchSetupView().roster().playerCount() == before.roster().playerCount() - 1,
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
        var saved = SetupPersistenceTestFixture.WaitingSnapshot.capture(manager);
        try {
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, manager.rosterEditor.applyPreset("auto_standard", 5), GameConfigOverrides.none()));
            manager.configuration.onParticipantCountChanged(5, 6);
            awaitStorage(manager);
            helper.assertTrue(manager.configuration().waitingConfig().roster().configuration().publicCounts().total() == 6, "Untouched preset must adapt to supported counts");
            helper.assertTrue(SetupPersistenceTestFixture.persistedWaiting().roster().automaticallyAdapt(), "Automatic adaptation policy must persist");
            var supported = manager.configuration().waitingConfig();
            manager.configuration.onParticipantCountChanged(6, 2);
            helper.assertTrue(manager.configuration().waitingConfig().equals(supported), "Unsupported counts must retain the roster");
            manager.configuration().setRoleEnabled("washerwoman", false);
            awaitStorage(manager);
            var customized = manager.configuration().waitingConfig();
            helper.assertFalse(customized.roster().automaticallyAdapt(), "Manual customization must disable automatic adaptation");
            manager.configuration.onParticipantCountChanged(6, 7);
            helper.assertTrue(manager.configuration().waitingConfig().equals(customized), "Participant changes must not replace manual edits");
        } finally {
            saved.restore(manager);
        }
        helper.succeed();
    }

    private static void awaitStorage(GameManager manager) {
        SetupPersistenceTestFixture.await(manager,
            () -> !manager.configuration.saving() && (manager.hostedMaps == null || !manager.hostedMaps.blocked()));
    }
}

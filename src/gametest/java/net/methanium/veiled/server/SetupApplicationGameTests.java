package net.methanium.veiled.server;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.model.WaitingRosterConfig;
import net.methanium.veiled.connection.JoinState;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.methanium.veiled.server.runtime.VeiledOperationException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.server.presentation.MatchPacketSender;
import net.minecraft.server.MinecraftServer;
import java.util.*;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload.Status;
import net.minecraft.gametest.framework.GameTestHelper;

public final class SetupApplicationGameTests {
    @GameTest public void commitsOneCandidateAndReplaysTheOriginalAcknowledgment(GameTestHelper helper) throws Exception {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var actor = ObserverTestMatch.player(manager, "SetupTransaction");
        var guest = ObserverTestMatch.player(manager, "SetupGuest");
        var server = helper.getLevel().getServer();
        server.getPlayerList().op(new net.minecraft.server.players.NameAndId(actor.getGameProfile()),
            Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), Optional.empty());
        var previous = manager.configuration().waitingConfig();
        var path = FabricLoader.getInstance().getConfigDir().resolve("veiled/waiting.json");
        byte[] original = Files.exists(path) ? Files.readAllBytes(path) : null;
        try {
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, previous.roster(), GameConfigOverrides.none()));
            long before = manager.configuration.waitingConfigRevision();
            var patch = new SetupPatch(null, null, null, null, RolePoolOperation.ENABLE_ALL, List.of(), false,
                List.of(new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "7m")));
            var command = command(manager, UUID.randomUUID(), patch);
            var denied = await(manager, manager.setupApplications().apply(guest, command));
            helper.assertTrue(denied.status() == Status.FORBIDDEN, "Ordinary players must not commit setup");
            helper.assertTrue(manager.configuration.waitingConfigRevision() == before, "Denied setup changed the revision");
            var pending = manager.setupApplications().apply(actor, command);
            helper.assertTrue(manager.configuration.waitingConfigRevision() == before, "Admission advanced the revision before storage completion");
            helper.assertTrue(pending == manager.setupApplications().apply(actor, command), "Duplicate admission did not share the original operation");
            var result = await(manager, pending);
            helper.assertTrue(result.status() == Status.APPLIED, "Candidate was not applied");
            helper.assertTrue(manager.configuration.waitingConfigRevision() == before + 1, "Batch must commit exactly once");
            var committed = manager.configuration().waitingConfig();
            helper.assertTrue(committed.equals(manager.configStore.loadWaiting()), "Committed state was not persisted");
            helper.assertTrue(result.equals(await(manager, manager.setupApplications().apply(actor, command))), "Retry must return its original acknowledgment before checking revisions");
            helper.assertTrue(manager.configuration.waitingConfigRevision() == before + 1, "Retry committed twice");
            var reused = new ApplySetupPayload(command.roomEpoch(), command.operationId(), command.expectedConfigRevision(),
                command.expectedEditorContextRevision(), command.expectedRosterRevision(), SetupPatch.settings(List.of()));
            helper.assertTrue(await(manager, manager.setupApplications().apply(actor, reused)).status() == Status.INVALID, "Reused operation ID accepted a different body");
            var stale = new ApplySetupPayload(command.roomEpoch(), UUID.randomUUID(), command.expectedConfigRevision(),
                command.expectedEditorContextRevision(), command.expectedRosterRevision(), SetupPatch.settings(List.of(
                    new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "9m"))));
            helper.assertTrue(await(manager, manager.setupApplications().apply(actor, stale)).status() == Status.CONFLICT, "Stale patch must conflict");
            helper.assertTrue(committed.equals(manager.configuration().waitingConfig()), "Rejected patch changed committed state");
            var invalid = command(manager, UUID.randomUUID(), SetupPatch.settings(List.of(
                new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "bad duration"))));
            helper.assertTrue(await(manager, manager.setupApplications().apply(actor, invalid)).status() == Status.INVALID, "Malformed value accepted");
            helper.assertTrue(committed.equals(manager.configuration().waitingConfig()), "Invalid patch changed committed state");
            var service = manager.setupApplications();
            var candidate = service.candidate(SetupPatch.settings(List.of(
                new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "8m"))));
            helper.assertFalse(candidate.equals(committed), "Preview candidate must contain the proposed values");
            helper.assertTrue(committed.equals(manager.configuration().waitingConfig()), "Candidate evaluation mutated live state");
            var previewCommand = command(manager, UUID.randomUUID(), SetupPatch.settings(List.of(
                new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "8m"))));
            var preview = manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(previewCommand, 7));
            helper.assertTrue(preview.errorKey().isEmpty() && preview.book() != null && preview.editGeneration() == 7,
                "Candidate preview did not preserve request identity or project public content");
            helper.assertTrue(committed.equals(manager.configuration().waitingConfig()) && manager.configuration.waitingConfigRevision() == before + 1,
                "Preview changed committed configuration or its revision");
            var deniedPreview = manager.setupApplications().preview(guest, new SetupPreviewProtocol.Request(previewCommand, 8));
            helper.assertTrue(deniedPreview.book() == null && deniedPreview.settings() == null && !deniedPreview.errorKey().isEmpty(),
                "Unauthorized preview exposed draft content");
            var room = manager.roomPresence.view(actor);
            var token = room.readyToken();
            manager.roomPresence.beginWaitingPlacement(actor.getUUID());
            var unsafe=manager.roomPresence.setReady(actor,new SetRoomReadyPayload(token,true));
            helper.assertTrue(unsafe.status()==RoomReadyResultPayload.Status.NOT_WAITING_PARTICIPANT,"Readiness accepted before safe waiting placement");
            manager.roomPresence.waitingPlacementSucceeded(actor.getUUID());
            manager.roomPresence().publishReady(actor, new SetRoomReadyPayload(token, true));
            helper.assertTrue(manager.roomPresence.view(actor).players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.readiness() == net.methanium.veiled.network.view.setup.room.ReadyState.READY),
                "Current personal readiness was not retained");
            var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(actor.getGameProfile(), false);
            var obsolete = new net.minecraft.server.level.ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation());
            var staleConnection = manager.participantNetwork().tryAdmit(server, obsolete,
                net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic.READY);
            helper.assertTrue(staleConnection instanceof net.methanium.veiled.server.connection.network.AdmissionDecision.ObsoleteConnection,
                "A player object displaced from its connection must not reach readiness");
            var sharedField = WaitingRoomCoordinator.class.getDeclaredField("shared");
            sharedField.setAccessible(true);
            Object sharedReady = sharedField.get(manager.roomPresence);
            var acknowledgement = new AtomicReference<RoomReadyResultPayload>();
            var sender = manager.packetSender.get();
            var repeat = new SetRoomReadyPayload(token, true);
            manager.packetSender.set((player, payload) -> {
                if (player == actor && payload instanceof RoomReadyResultPayload readyReply) acknowledgement.set(readyReply);
                else sender.send(player, payload);
            });
            try {
                manager.roomPresence().publishReady(actor, repeat);
                var acknowledgementValue = acknowledgement.get();
                helper.assertTrue(acknowledgementValue != null && acknowledgementValue.operationId().equals(repeat.operationId()) && acknowledgementValue.ready(),
                    "Idempotent readiness must acknowledge the original operation");
                helper.assertTrue(sharedReady != null && sharedField.get(manager.roomPresence) == sharedReady,
                    "Idempotent readiness invalidated the shared view");
            } finally {
                manager.packetSender.set(sender);
            }
            manager.waitingVoice.refresh();
            helper.assertTrue(manager.roomPresence.view(actor).players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.readiness() == net.methanium.veiled.network.view.setup.room.ReadyState.READY),
                "Voice presentation invalidated personal readiness");
            manager.roomPresence.consumeReadiness();
            var nextCycle=manager.roomPresence.view(actor);
            helper.assertTrue(nextCycle.waitingCycle()==room.waitingCycle()+1,"Returning to stable waiting did not advance the cycle");
            helper.assertTrue(manager.roomPresence.view(actor).waitingCycle()==nextCycle.waitingCycle(),"Repeated waiting projection advanced the cycle twice");
            helper.assertFalse(nextCycle.players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.readiness() == net.methanium.veiled.network.view.setup.room.ReadyState.READY),"Consumed readiness survived into a rematch");
            var oldCycle=manager.roomPresence.setReady(actor,new SetRoomReadyPayload(token,true));
            helper.assertTrue(oldCycle.status()==RoomReadyResultPayload.Status.CONTEXT_CHANGED,"Old-cycle readiness was not explicitly rejected");
            token=nextCycle.readyToken();
            manager.roomPresence().publishReady(actor,new SetRoomReadyPayload(token,true));
            var changedRules = await(manager, manager.setupApplications().apply(actor, command(manager, UUID.randomUUID(), new SetupPatch(null, null, null, null,
                RolePoolOperation.DISABLE_ALL, List.of(), false, List.of()))));
            helper.assertTrue(changedRules.status() == Status.APPLIED, "Changed rules were not committed");
            manager.roomPresence().publishReady(actor, new SetRoomReadyPayload(token, true));
            helper.assertFalse(manager.roomPresence.view(actor).players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.readiness() == net.methanium.veiled.network.view.setup.room.ReadyState.READY),
                "Old readiness survived a public rule change");
            var stalePreview = manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(previewCommand, 9));
            helper.assertTrue(stalePreview.errorKey().equals("error.veiled.setup.conflict") && stalePreview.book() == null,
                "Stale preview did not reject its old configuration base");
            var start = new net.methanium.veiled.network.payload.match.StartMatchPayload(manager.roomEpoch(), UUID.randomUUID(), Long.MAX_VALUE);
            var rejectedStart = manager.setupApplications().start(actor, start);
            helper.assertTrue(rejectedStart.status() != Status.APPLIED && rejectedStart.equals(manager.setupApplications().start(actor, start)),
                "Rejected start retry changed its acknowledgment");
        } finally {
            manager.configuration.replaceWaitingConfigForTest(previous);
            if (original == null) Files.deleteIfExists(path); else Files.write(path, original);
            server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(actor.getGameProfile()));
            server.getPlayerList().remove(actor); server.getPlayerList().remove(guest);
        }
        helper.succeed();
    }

    @GameTest public void previewMatchesCommittedCandidateProjection(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var actor = ObserverTestMatch.player(manager, "SetupProjection");
        var identity = new net.minecraft.server.players.NameAndId(actor.getGameProfile());
        server.getPlayerList().op(identity, Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), Optional.empty());
        var previous = manager.configuration.waitingConfig();
        var existing = manager.connections().waitingPlayerStatuses();
        var players = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var path = FabricLoader.getInstance().getConfigDir().resolve("veiled/waiting.json");
        byte[] original = Files.exists(path) ? Files.readAllBytes(path) : null;
        String id = "setup_projection_" + UUID.randomUUID().toString().replace("-", "");
        var origin = new PositionRegion(0, 80, 0, 0, 0, 1);
        var slots = players.stream().map(player -> new PlayerSlot(origin, origin)).toList();
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id, new CircularPlayArea(0, 0, 3),
            new VerticalPlayBounds(70, 90), origin, slots, List.of(origin), GameConfigs.standard(), 1, origin);
        String invalidId = id + "_invalid";
        var invalidMap = new MapDefinition(MapDefinition.CURRENT_SCHEMA, invalidId, invalidId, invalidId, map.playArea(),
            map.verticalBounds(), origin, slots, List.of(origin), invalidVoterTurns(GameConfigs.standard()), 1, origin);
        manager.maps().save(map);
        manager.maps().installPersisted(new net.methanium.veiled.map.persistence.MapRepository.PersistedDefinition(invalidMap, false));
        try {
            for (var row : existing) manager.waitingRoster.setState(row.playerId(), row.name(), JoinState.EXPLICIT_NO);
            for (var player : players) manager.waitingRoster.setState(player, "ProjectionProbe", JoinState.EXPLICIT_YES);
            var roster = new WaitingRosterConfig(new RosterConfiguration(new RosterCounts(2, 1, 0, 1),
                Set.of("hunter", "imp", "snitch", "recluse", "monk", "soldier", "chef", "washerwoman",
                    "empath", "fortune_teller", "hostage")), null);
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, roster, GameConfigOverrides.none()));
            var before = manager.configuration.setupSnapshot(SetupSnapshotPayload.PUSH);
            var beforeBook = manager.configuration.bookReferenceView();
            var patch = new SetupPatch(new SetupPatch.MapSelection(id, false), null, null, null, null, List.of(), false,
                List.of(new ApplyGameSettingOverridesPayload.Change("hunterTrophyThreshold", false, "3")));
            var operation = command(manager, UUID.randomUUID(), patch);
            var preview = manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(operation, 1));
            helper.assertTrue(preview.errorKey().isEmpty() && preview.book() != null && preview.settings() != null,
                "Map candidate failed to project");
            helper.assertTrue(preview.roster().issues().stream().anyMatch(issue -> issue.code().contains("hunter_snitch")),
                "Preview omitted the publicly possible Hunter and Snitch interaction warning");
            helper.assertTrue(preview.roster().issues().stream().anyMatch(issue -> issue.code().contains("hunter_hostage")),
                "Preview omitted other public synergy warnings");
            helper.assertTrue(preview.book().publicRoleRules().stream().anyMatch(rule -> rule.ruleId().equals("hunter_snitch")),
                "Preview omitted the Hunter and Snitch public book rule");
            var presets = preview.roster().presets().stream().map(preset -> preset.id()).toList();
            helper.assertTrue(presets.equals(presets.stream().sorted().toList()), "Preview preset order changed");
            helper.assertTrue(preview.book().publicRoleRules().stream().anyMatch(rule -> rule.ruleId().equals("hunter_threshold")
                && rule.arguments().equals(List.of(net.methanium.veiled.network.view.reference.PublicRuleArgumentView.number("count", 3)))),
                "Preview used the live role values instead of the candidate's override");
            helper.assertTrue(before.equals(manager.configuration.setupSnapshot(SetupSnapshotPayload.PUSH))
                && beforeBook.equals(manager.configuration.bookReferenceView()), "Preview changed a live projection or revision");
            var acknowledgment = await(manager, manager.setupApplications().apply(actor, operation));
            helper.assertTrue(acknowledgment.status() == Status.APPLIED, "Previewed candidate did not commit");
            var live = manager.configuration.setupSnapshot(SetupSnapshotPayload.PUSH);
            var expectedRoster = preview.roster();
            helper.assertTrue(live.rosterSetup().equals(new RosterSetupView(live.rosterSetup().revision(),
                expectedRoster.sourcePresetId(), expectedRoster.playerCount(), expectedRoster.presets(), expectedRoster.archetypes(),
                expectedRoster.roles(), expectedRoster.issues())), "Preview and committed roster facts differ");
            helper.assertTrue(preview.book().publicRoleRules().equals(manager.configuration.bookReferenceView().publicRoleRules()),
                "Preview and committed book rules differ");

            var invalidRoster = new SetupPatch(null, null, null, null, RolePoolOperation.DISABLE_ALL,
                List.of(new SetupPatch.RoleChange("goon", true)), false, List.of());
            var invalidPreview = manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(
                command(manager, UUID.randomUUID(), invalidRoster), 2));
            helper.assertTrue(invalidPreview.errorKey().isEmpty() && !invalidPreview.roster().valid(),
                "An invalid roster must return its diagnostics");
            helper.assertTrue(invalidPreview.roster().roles().stream().anyMatch(entry -> entry.enabled() && entry.role().id().equals("goon"))
                && invalidPreview.roster().roles().stream().noneMatch(entry -> entry.role().id().equals("goon_burdener")),
                "Preview split the Goon family");
            checkUnavailableProjections(helper, manager, actor, roster, invalidId);
        } finally {
            manager.configuration.replaceWaitingConfigForTest(previous);
            for (var player : players) manager.waitingRoster.setState(player, "ProjectionProbe", JoinState.UNDECIDED);
            for (var row : existing) manager.waitingRoster.setState(row.playerId(), row.name(), row.state());
            if (original == null) Files.deleteIfExists(path); else Files.write(path, original);
            manager.maps().delete(id);
            manager.maps().installDeleted(invalidId);
            server.getPlayerList().deop(identity);
            server.getPlayerList().remove(actor);
        }
        helper.succeed();
    }

    private static void checkUnavailableProjections(GameTestHelper helper, GameManager manager,
            net.minecraft.server.level.ServerPlayer actor, WaitingRosterConfig roster, String invalidId) {
        String missing = invalidId + "_missing";
        var missingPatch = new SetupPatch(new SetupPatch.MapSelection(missing, false), null, null, null, null, List.of(), false, List.of());
        var absent = manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(
            command(manager, UUID.randomUUID(), missingPatch), 3));
        helper.assertTrue(absent.errorKey().equals("error.veiled.map.unknown_id"), "Missing map lost its error envelope");
        var emptyPatch = SetupPatch.settings(List.of());
        var retainedCommand = command(manager, UUID.randomUUID(), emptyPatch);
        manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(missing, roster, GameConfigOverrides.none()));
        // Characterizes current policy: room revisions resolve the retained map, so preview escapes its error envelope
        try {
            manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(retainedCommand, 4));
            throw new AssertionError("Retained missing map unexpectedly produced a preview");
        } catch (VeiledOperationException expected) {
            helper.assertTrue(expected.translationKey().orElseThrow().equals(absent.errorKey()), "Retained missing map changed its error");
        }
        helper.assertTrue(manager.configuration.rosterSetupView() != null, "Missing map prevented live roster publication");
        try {
            manager.configuration.bookReferenceView();
            throw new AssertionError("Missing map should fail live reference projection for publication retry");
        } catch (VeiledOperationException expected) {
            helper.assertTrue(expected.translationKey().orElseThrow().equals(absent.errorKey()), "Live reference lost the missing-map error");
        }

        manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(invalidId, roster, GameConfigOverrides.none()));
        var invalid = manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(
            command(manager, UUID.randomUUID(), emptyPatch), 5));
        helper.assertTrue(invalid.errorKey().equals("error.veiled.setup.unexpected"), "Invalid map settings changed the preview error envelope");
        helper.assertTrue(manager.configuration.bookReferenceView().publicRoleRules().stream()
            .anyMatch(rule -> rule.ruleId().equals("configuration_invalid")), "Live reference omitted unresolved invalid rules");

        manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, roster, GameConfigOverrides.none()));
        var unselected = manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(
            command(manager, UUID.randomUUID(), emptyPatch), 6));
        helper.assertTrue(unselected.errorKey().isEmpty() && unselected.settings() == null
            && unselected.book().publicRoleRules().equals(manager.configuration.bookReferenceView().publicRoleRules())
            && unselected.book().publicRoleRules().stream().anyMatch(rule -> rule.ruleId().equals("map_unselected")),
            "Preview and live reference differ for an unselected map");
    }

    // The canonical record constructor skips validation, like a persisted map edited by hand
    private static GameConfig invalidVoterTurns(GameConfig source) throws ReflectiveOperationException {
        var components = GameConfig.class.getRecordComponents();
        var values = new Object[components.length];
        for (int i = 0; i < components.length; i++) values[i] = switch (components[i].getName()) {
            case "voterTurnMinTicks" -> 200L;
            case "voterTurnMaxTicks" -> 20L;
            default -> components[i].getAccessor().invoke(source);
        };
        var types = java.util.Arrays.stream(components).map(java.lang.reflect.RecordComponent::getType).toArray(Class<?>[]::new);
        return GameConfig.class.getDeclaredConstructor(types).newInstance(values);
    }

    private static ApplySetupPayload command(GameManager manager, UUID operation, SetupPatch patch) {
        return new ApplySetupPayload(manager.roomEpoch(), operation, manager.configuration.waitingConfigRevision(),
            manager.roomPresence.editorRevision(), manager.roomPresence.rosterRevision(), patch);
    }

    private static SetupApplyResultPayload await(GameManager manager, java.util.concurrent.CompletableFuture<SetupApplyResultPayload> result) {
        // Only the test drives completion synchronously. Production consumes storage from recovery ticks.
        SetupPersistenceTestFixture.await(manager, result::isDone);
        return result.join();
    }

    public static final class ClientFixture {
        private final GameManager manager;
        private final WaitingConfig previous;
        private final MatchPacketSender sender;
        private final Path path;
        private final byte[] stored;
        private final String map;
        private final AtomicReference<SetupApplyResultPayload> first = new AtomicReference<>();
        private final AtomicReference<SetupApplyResultPayload> replay = new AtomicReference<>();

        public ClientFixture(MinecraftServer server) {
            manager = ServerRuntime.get(server);
            previous = manager.configuration.waitingConfig();
            sender = manager.packetSender.get();
            path = FabricLoader.getInstance().getConfigDir().resolve("veiled/waiting.json");
            try { stored = Files.exists(path) ? Files.readAllBytes(path) : null; }
            catch (java.io.IOException failure) { throw new AssertionError(failure); }

            map = "setup_client_" + UUID.randomUUID().toString().replace("-", "");
            var origin = new PositionRegion(0, 80, 0, 0, 0, 1);
            manager.maps().save(new MapDefinition(MapDefinition.CURRENT_SCHEMA, map, map, map, new CircularPlayArea(0, 0, 3),
                new VerticalPlayBounds(70, 90), origin, List.of(new PlayerSlot(origin, origin)), List.of(origin),
                GameConfigs.standard(), 1, origin));
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(map, previous.roster(), GameConfigOverrides.none()));
        }

        public void holdMutationSnapshots() {
            long base = manager.configuration.waitingConfigRevision();
            manager.packetSender.set((player, payload) -> {
                if (payload instanceof SetupApplyResultPayload result) {
                    if (first.compareAndSet(null, result)) return;
                    replay.compareAndSet(null, result);
                }
                if (payload instanceof SetupSnapshotPayload snapshot && snapshot.configRevision() > base) return;
                sender.send(player, payload);
            });
        }

        public SetupApplyResultPayload first() { return first.get(); }
        public SetupApplyResultPayload replay() { return replay.get(); }

        public void releaseSnapshot(MinecraftServer server) {
            manager.packetSender.set(sender);
            manager.setupAccess().sendSetupSnapshot(server.getPlayerList().getPlayers().getFirst(), SetupSnapshotPayload.PUSH);
        }

        public void restore() {
            manager.packetSender.set(sender);
            manager.configuration.replaceWaitingConfigForTest(previous);
            try {
                if (stored == null) Files.deleteIfExists(path); else Files.write(path, stored);
            } catch (java.io.IOException failure) { throw new AssertionError(failure); }
            manager.maps().delete(map);
        }
    }
}

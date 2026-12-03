package net.methanium.veiled.server;

import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigOverridesEditor;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.model.WaitingRosterConfig;
import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.connection.JoinState;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.network.view.setup.room.ReadyState;
import net.methanium.veiled.network.view.setup.room.ReadyToken;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.methanium.veiled.server.assembly.ServerStorageServices;

import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload;
import net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload;
import net.methanium.veiled.network.payload.setup.roster.RolePoolOperation;
import net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload;
import net.methanium.veiled.network.payload.setup.snapshot.ApplySetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupPatch;
import net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.methanium.veiled.server.presentation.MatchPacketSender;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload.Status;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class SetupApplicationGameTests {
    @GameTest(environment = "veiled-gametest:isolated_setup_transaction", maxTicks = 50000)
    public void commitsOneCandidateAndReplaysTheOriginalAcknowledgment(GameTestHelper helper) throws Exception {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var actor = ObserverTestMatch.player(manager, "SetupTransaction");
        var guest = ObserverTestMatch.player(manager, "SetupGuest");
        var server = helper.getLevel().getServer();
        server.getPlayerList().op(new net.minecraft.server.players.NameAndId(actor.getGameProfile()),
            Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), Optional.empty());
        var previous = manager.configuration().waitingConfig();
        var saved = SetupPersistenceTestFixture.WaitingSnapshot.capture(manager);
        manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, previous.roster(), GameConfigOverrides.none()));
        long before = manager.configuration.waitingConfigRevision();
        var patch = new SetupPatch(null, null, null, null, RolePoolOperation.ENABLE_ALL, List.of(), false,
            List.of(new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "7m")));
        var command = command(manager, UUID.randomUUID(), patch);
        var test = CompletableFuture.completedFuture((Void) null).thenCompose(ignored -> {
            var denied = manager.setupApplications().apply(guest, command).resultNow();
            helper.assertTrue(denied.status() == Status.FORBIDDEN, "Ordinary players must not commit setup");
            helper.assertTrue(manager.configuration.waitingConfigRevision() == before, "Denied setup changed the revision");
            var pending = manager.setupApplications().apply(actor, command);
            helper.assertTrue(manager.configuration.waitingConfigRevision() == before, "Admission advanced the revision before storage completion");
            helper.assertTrue(pending == manager.setupApplications().apply(actor, command), "Duplicate admission did not share the original operation");
            return pending;
        }).thenApplyAsync(result -> {
            helper.assertTrue(result.status() == Status.APPLIED, "Candidate was not applied");
            helper.assertTrue(manager.configuration.waitingConfigRevision() == before + 1, "Batch must commit exactly once");
            var committed = manager.configuration().waitingConfig();
            helper.assertTrue(committed.equals(persistedWaiting()), "Committed state was not persisted");
            helper.assertTrue(result.equals(manager.setupApplications().apply(actor, command).resultNow()), "Retry must return its original acknowledgment before checking revisions");
            helper.assertTrue(manager.configuration.waitingConfigRevision() == before + 1, "Retry committed twice");
            var reused = new ApplySetupPayload(command.roomEpoch(), command.operationId(), command.expectedConfigRevision(),
                command.expectedEditorContextRevision(), command.expectedRosterRevision(), SetupPatch.settings(List.of()));
            helper.assertTrue(manager.setupApplications().apply(actor, reused).resultNow().status() == Status.INVALID, "Reused operation ID accepted a different body");
            var stale = new ApplySetupPayload(command.roomEpoch(), UUID.randomUUID(), command.expectedConfigRevision(),
                command.expectedEditorContextRevision(), command.expectedRosterRevision(), SetupPatch.settings(List.of(
                    new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "9m"))));
            helper.assertTrue(manager.setupApplications().apply(actor, stale).resultNow().status() == Status.CONFLICT, "Stale patch must conflict");
            helper.assertTrue(committed.equals(manager.configuration().waitingConfig()), "Rejected patch changed committed state");
            var invalid = command(manager, UUID.randomUUID(), SetupPatch.settings(List.of(
                new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "bad duration"))));
            helper.assertTrue(manager.setupApplications().apply(actor, invalid).resultNow().status() == Status.INVALID, "Malformed value accepted");
            helper.assertTrue(committed.equals(manager.configuration().waitingConfig()), "Invalid patch changed committed state");
            var service = manager.setupApplications();
            var candidate = service.candidate(SetupPatch.settings(List.of(
                new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "8m"))));
            helper.assertFalse(candidate.equals(committed), "Preview candidate must contain the proposed values");
            helper.assertTrue(committed.equals(manager.configuration().waitingConfig()), "Candidate evaluation mutated live state");
            return committed;
        }, server).thenComposeAsync(committed -> {
            var previewCommand = command(manager, UUID.randomUUID(), SetupPatch.settings(List.of(
                new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "8m"))));
            return manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(previewCommand, 7))
                .thenComposeAsync(preview -> {
                    helper.assertTrue(preview.errorKey().isEmpty() && preview.book() != null && preview.editGeneration() == 7,
                        "Candidate preview did not preserve request identity or project public content");
                    helper.assertTrue(committed.equals(manager.configuration().waitingConfig()) && manager.configuration.waitingConfigRevision() == before + 1,
                        "Preview changed committed configuration or its revision");
                    var deniedPreview = manager.setupApplications().preview(guest, new SetupPreviewProtocol.Request(previewCommand, 8)).resultNow();
                    helper.assertTrue(deniedPreview.book() == null && deniedPreview.settings() == null && !deniedPreview.errorKey().isEmpty(),
                        "Unauthorized preview exposed draft content");
                    var nextToken = checkReadiness(helper, manager, actor);
                    return manager.setupApplications().apply(actor, command(manager, UUID.randomUUID(), new SetupPatch(null, null, null, null,
                        RolePoolOperation.DISABLE_ALL, List.of(), false, List.of()))).thenAcceptAsync(changedRules -> {
                        helper.assertTrue(changedRules.status() == Status.APPLIED, "Changed rules were not committed");
                        manager.roomPresence().publishReady(actor, new SetRoomReadyPayload(nextToken, true));
                        helper.assertFalse(manager.roomPresence.view(actor).players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.readiness() == ReadyState.READY),
                            "Old readiness survived a public rule change");
                        var stalePreview = manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(previewCommand, 9)).resultNow();
                        helper.assertTrue(stalePreview.errorKey().equals("error.veiled.setup.conflict") && stalePreview.book() == null,
                            "Stale preview did not reject its old configuration base");
                        var start = new net.methanium.veiled.network.payload.match.StartMatchPayload(manager.roomEpoch(), UUID.randomUUID(), Long.MAX_VALUE);
                        var rejectedStart = manager.setupApplications().start(actor, start);
                        helper.assertTrue(rejectedStart.status() != Status.APPLIED && rejectedStart.equals(manager.setupApplications().start(actor, start)),
                            "Rejected start retry changed its acknowledgment");
                    }, server);
                }, server);
        }, server);
        finish(helper, manager, test, saved, () -> {
            server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(actor.getGameProfile()));
            server.getPlayerList().remove(actor);
            server.getPlayerList().remove(guest);
        });
    }

    private static ReadyToken checkReadiness(GameTestHelper helper, GameManager manager, ServerPlayer actor) {
        var room = manager.roomPresence.view(actor);
        var token = room.readyToken();
        manager.roomPresence.beginWaitingPlacement(actor.getUUID());
        var unsafe = manager.roomPresence.setReady(actor, new SetRoomReadyPayload(token, true));
        helper.assertTrue(unsafe.status() == RoomReadyResultPayload.Status.NOT_WAITING_PARTICIPANT, "Readiness accepted before safe waiting placement");
        manager.roomPresence.waitingPlacementSucceeded(actor.getUUID());
        manager.roomPresence().publishReady(actor, new SetRoomReadyPayload(token, true));
        helper.assertTrue(manager.roomPresence.view(actor).players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.readiness() == ReadyState.READY),
            "Current personal readiness was not retained");
        var obsolete = ObserverTestMatch.obsoletePlayer(actor);
        var staleConnection = manager.participantNetwork().tryAdmit(manager.server, obsolete,
            net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic.READY);
        helper.assertTrue(staleConnection instanceof net.methanium.veiled.server.connection.network.AdmissionDecision.ObsoleteConnection,
            "A player object displaced from its connection must not reach readiness");
        Object sharedReady = sharedReady(manager);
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
            helper.assertTrue(sharedReady != null && sharedReady(manager) == sharedReady,
                "Idempotent readiness invalidated the shared view");
        } finally {
            manager.packetSender.set(sender);
        }
        manager.waitingVoice.refresh();
        helper.assertTrue(manager.roomPresence.view(actor).players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.readiness() == ReadyState.READY),
            "Voice presentation invalidated personal readiness");
        manager.roomPresence.consumeReadiness();
        var nextCycle = manager.roomPresence.view(actor);
        helper.assertTrue(nextCycle.waitingCycle() == room.waitingCycle() + 1, "Returning to stable waiting did not advance the cycle");
        helper.assertTrue(manager.roomPresence.view(actor).waitingCycle() == nextCycle.waitingCycle(), "Repeated waiting projection advanced the cycle twice");
        helper.assertFalse(nextCycle.players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.readiness() == ReadyState.READY),"Consumed readiness survived into a rematch");
        var oldCycle = manager.roomPresence.setReady(actor, new SetRoomReadyPayload(token, true));
        helper.assertTrue(oldCycle.status() == RoomReadyResultPayload.Status.CONTEXT_CHANGED, "Old-cycle readiness was not explicitly rejected");
        var nextToken = nextCycle.readyToken();
        manager.roomPresence().publishReady(actor, new SetRoomReadyPayload(nextToken, true));
        return nextToken;
    }

    @GameTest(environment = "veiled-gametest:isolated_setup_projection", maxTicks = 50000)
    public void previewMatchesCommittedCandidateProjection(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var actor = ObserverTestMatch.player(manager, "SetupProjection");
        var identity = new net.minecraft.server.players.NameAndId(actor.getGameProfile());
        server.getPlayerList().op(identity, Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), Optional.empty());
        var existing = manager.connections().waitingPlayerStatuses();
        var players = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var saved = SetupPersistenceTestFixture.WaitingSnapshot.capture(manager);
        String id = "setup_projection_" + UUID.randomUUID().toString().replace("-", "");
        SetupPersistenceTestFixture.publishMap(manager, id, id, players.size(), GameConfigs.standard());
        var roster = new WaitingRosterConfig(new RosterConfiguration(new RosterCounts(2, 1, 0, 1),
            Set.of("hunter", "imp", "snitch", "recluse", "monk", "soldier", "chef", "washerwoman",
                "empath", "fortune_teller", "hostage")), null);
        var test = CompletableFuture.completedFuture((Void) null).thenCompose(ignored -> {
            for (var row : existing) manager.waitingRoster.setState(row.playerId(), row.name(), JoinState.EXPLICIT_NO);
            for (var player : players) manager.waitingRoster.setState(player, "ProjectionProbe", JoinState.EXPLICIT_YES);
            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, roster, GameConfigOverrides.none()));
            return manager.configuration.waitingPublicRoster().completion();
        }).thenComposeAsync(ignored -> {
            manager.configuration.publishPendingConfiguration(server.getTickCount());
            var before = manager.configuration.setupSnapshot(SetupSnapshotPayload.PUSH);
            var beforeBook = manager.configuration.bookReferenceView();
            var patch = new SetupPatch(new SetupPatch.MapSelection(id, false), null, null, null, null, List.of(), false,
                List.of(new ApplyGameSettingOverridesPayload.Change("hunterTrophyThreshold", false, "3")));
            var operation = command(manager, UUID.randomUUID(), patch);
            return manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(operation, 1))
                .thenComposeAsync(preview -> {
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
                    helper.assertTrue(before.equals(manager.configuration.setupSnapshot(SetupSnapshotPayload.PUSH)),
                        "Preview changed the live setup snapshot or its revision");
                    helper.assertTrue(beforeBook.equals(manager.configuration.bookReferenceView()),
                        "Preview changed the live book projection or its revision");
                    return manager.setupApplications().apply(actor, operation).thenComposeAsync(acknowledgment -> {
                        helper.assertTrue(acknowledgment.status() == Status.APPLIED, "Previewed candidate did not commit");
                        return manager.configuration.waitingPublicRoster().completion();
                    }, server).thenAcceptAsync(prepared -> {
                        manager.configuration.publishPendingConfiguration(server.getTickCount());
                        var live = manager.configuration.setupSnapshot(SetupSnapshotPayload.PUSH);
                        var expectedRoster = preview.roster();
                        helper.assertTrue(live.rosterSetup().equals(new RosterSetupView(live.rosterSetup().revision(),
                            expectedRoster.sourcePresetId(), expectedRoster.playerCount(), expectedRoster.presets(), expectedRoster.archetypes(),
                            expectedRoster.roles(), expectedRoster.issues())), "Preview and committed roster facts differ");
                        helper.assertTrue(preview.book().publicRoleRules().equals(manager.configuration.bookReferenceView().publicRoleRules()),
                            "Preview and committed book rules differ");
                    }, server);
                }, server);
        }, server).thenComposeAsync(ignored -> {
            var invalidRoster = new SetupPatch(null, null, null, null, RolePoolOperation.DISABLE_ALL,
                List.of(new SetupPatch.RoleChange("goon", true)), false, List.of());
            return manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(
                command(manager, UUID.randomUUID(), invalidRoster), 2));
        }, server).thenComposeAsync(invalidPreview -> {
            helper.assertTrue(invalidPreview.errorKey().isEmpty() && !invalidPreview.roster().valid(),
                "An invalid roster must return its diagnostics");
            helper.assertTrue(invalidPreview.roster().roles().stream().anyMatch(entry -> entry.enabled() && entry.role().id().equals("goon"))
                && invalidPreview.roster().roles().stream().noneMatch(entry -> entry.role().id().equals("goon_burdener")),
                "Preview split the Goon family");
            return checkUnavailableProjections(helper, manager, actor, roster, id);
        }, server);
        finish(helper, manager, test, saved, () -> {
            for (var player : players) manager.waitingRoster.setState(player, "ProjectionProbe", JoinState.UNDECIDED);
            for (var row : existing) manager.waitingRoster.setState(row.playerId(), row.name(), row.state());
            manager.maps().delete(id);
            server.getPlayerList().deop(identity);
            server.getPlayerList().remove(actor);
        });
    }

    private static CompletableFuture<Void> checkUnavailableProjections(GameTestHelper helper, GameManager manager,
            ServerPlayer actor, WaitingRosterConfig roster, String mapId) {
        String missing = mapId + "_missing";
        var missingPatch = new SetupPatch(new SetupPatch.MapSelection(missing, false), null, null, null, null, List.of(), false, List.of());
        var absent = manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(
            command(manager, UUID.randomUUID(), missingPatch), 3)).resultNow();
        helper.assertTrue(absent.errorKey().equals("error.veiled.map.unknown_id"), "Missing map lost its error envelope");
        var emptyPatch = SetupPatch.settings(List.of());
        manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(missing, roster, GameConfigOverrides.none()));
        var retained = manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(
            command(manager, UUID.randomUUID(), emptyPatch), 4)).resultNow();
        helper.assertTrue(retained.errorKey().equals(absent.errorKey()), "Retained missing map changed its error");
        helper.assertTrue(manager.configuration.rosterSetupView() != null, "Missing map prevented live roster publication");
        helper.assertTrue(manager.configuration.bookReferenceView().publicRoleRules().stream()
            .anyMatch(rule -> rule.ruleId().equals("configuration_invalid")), "Live reference omitted unresolved rules for a missing map");

        var invalidOverrides = GameConfigOverridesEditor.set(GameConfigOverrides.none(), GameSettingKey.VOTER_TURN_MIN_TICKS, "10s");
        manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(mapId, roster, invalidOverrides));
        return manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(
            command(manager, UUID.randomUUID(), emptyPatch), 5)).thenComposeAsync(invalid -> {
            helper.assertTrue(invalid.errorKey().equals("error.veiled.setup.unexpected"), "Invalid map settings changed the preview error envelope");
            helper.assertTrue(manager.configuration.bookReferenceView().publicRoleRules().stream()
                .anyMatch(rule -> rule.ruleId().equals("configuration_invalid")), "Live reference omitted unresolved invalid rules");

            manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(null, roster, GameConfigOverrides.none()));
            manager.configuration.waitingPublicRoster();
            return manager.setupApplications().preview(actor, new SetupPreviewProtocol.Request(
                command(manager, UUID.randomUUID(), emptyPatch), 6));
        }, manager.server).thenAcceptAsync(unselected -> helper.assertTrue(
            unselected.errorKey().isEmpty() && unselected.settings() == null
                && unselected.book().publicRoleRules().equals(manager.configuration.bookReferenceView().publicRoleRules())
                && unselected.book().publicRoleRules().stream().anyMatch(rule -> rule.ruleId().equals("map_unselected")),
            "Preview and live reference differ for an unselected map"), manager.server);
    }

    private static ApplySetupPayload command(GameManager manager, UUID operation, SetupPatch patch) {
        return new ApplySetupPayload(manager.roomEpoch(), operation, manager.configuration.waitingConfigRevision(),
            manager.roomPresence.editorRevision(), manager.roomPresence.rosterRevision(), patch);
    }

    private static WaitingConfig persistedWaiting() {
        try {
            return SetupPersistenceTestFixture.persistedWaiting();
        } catch (java.io.IOException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Object sharedReady(GameManager manager) {
        try {
            var sharedField = WaitingRoomCoordinator.class.getDeclaredField("shared");
            sharedField.setAccessible(true);
            return sharedField.get(manager.roomPresence);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    static void finish(GameTestHelper helper, GameManager manager, CompletableFuture<Void> test,
            SetupPersistenceTestFixture.WaitingSnapshot saved, Runnable cleanup) {
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(test.isDone() && !manager.configuration.saving(),
            "Setup operation is still pending")).thenExecute(() -> {
                try {
                    saved.restoreSettled(manager);
                    cleanup.run();
                } catch (java.io.IOException failure) {
                    helper.fail("Could not restore the setup fixture: " + failure);
                }
                if (test.isCompletedExceptionally()) {
                    var failure = test.exceptionNow();
                    if (failure instanceof net.minecraft.gametest.framework.GameTestAssertException assertion) throw assertion;
                    helper.fail("Setup test failed: " + failure);
                }
            }).thenSucceed();
    }

    public static final class ClientFixture {
        private final GameManager manager;
        private final MatchPacketSender sender;
        private final SetupPersistenceTestFixture.WaitingSnapshot saved;
        private final List<String> mapIds;
        private final AtomicReference<SetupApplyResultPayload> first = new AtomicReference<>();
        private final AtomicReference<SetupApplyResultPayload> replay = new AtomicReference<>();

        public ClientFixture(MinecraftServer server) {
            this(server, List.of("setup_client_" + UUID.randomUUID().toString().replace("-", "")));
            manager.configuration.replaceWaitingConfigForTest(selection());
        }

        public ClientFixture(MinecraftServer server, List<String> mapIds) {
            manager = ServerRuntime.get(server);
            sender = manager.packetSender.get();
            this.mapIds = List.copyOf(mapIds);
            try { saved = SetupPersistenceTestFixture.WaitingSnapshot.capture(manager); }
            catch (IOException failure) { throw new AssertionError(failure); }

            for (var map : mapIds) SetupPersistenceTestFixture.publishMap(manager, map, map, 1, GameConfigs.standard());
        }

        private WaitingConfig selection() {
            return new WaitingConfig(mapIds.getFirst(), saved.config().roster(), GameConfigOverrides.none());
        }

        public void persistSelection() {
            var committed = manager.configuration.commitWaitingConfig(selection());
            SetupPersistenceTestFixture.await(manager, committed::isDone);
            committed.join();
            requirePersistedMap(mapIds.getFirst());
        }

        public void requirePersistedMap(String id) {
            try {
                if (!id.equals(SetupPersistenceTestFixture.persistedWaiting().mapId())) {
                    throw new AssertionError("Server did not persist map selection " + id);
                }
            } catch (IOException failure) {
                throw new AssertionError(failure);
            }
        }

        public void removeSelectedPublicationDefinition() {
            var maps = manager.maps();
            var identity = maps.sourceCatalogueEntry(mapIds.getFirst()).orElseThrow().identity();
            try {
                var manifest = maps.publications().orElseThrow().committedManifest(identity.operationId()).orElseThrow();
                var digest = manifest.artifacts().get(ArtifactKind.MAP_DEFINITION).blob().digest().hex();
                var source = ServerStorageServices.paths(null).standalonePathSourceDirectory();
                Files.delete(source.resolve("database/publication-blobs/objects").resolve(digest));
                var failure = maps.verifyPublication(identity);
                if (failure.publication() != null || !maps.settlePublicationVerification(identity, failure)) {
                    throw new AssertionError("Missing definition did not make the committed native head unavailable");
                }
            } catch (IOException | SQLException failure) {
                throw new AssertionError(failure);
            }
            manager.configuration.invalidateSetupProjection();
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
            try { saved.restoreAndDeleteMaps(manager, mapIds.toArray(String[]::new)); }
            catch (IOException failure) { throw new AssertionError(failure); }
        }
    }
}

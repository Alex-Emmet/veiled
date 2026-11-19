package net.methanium.veiled.server;

import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.WaitingConfig;

import java.nio.file.Files;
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
            var service = new SetupApplicationService(manager);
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
            helper.assertTrue(manager.roomPresence.view(actor).players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.ready()),
                "Current personal readiness was not retained");
            manager.waitingVoice.refresh();
            helper.assertTrue(manager.roomPresence.view(actor).players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.ready()),
                "Voice presentation invalidated personal readiness");
            manager.roomPresence.consumeReadiness();
            var nextCycle=manager.roomPresence.view(actor);
            helper.assertTrue(nextCycle.waitingCycle()==room.waitingCycle()+1,"Returning to stable waiting did not advance the cycle");
            helper.assertTrue(manager.roomPresence.view(actor).waitingCycle()==nextCycle.waitingCycle(),"Repeated waiting projection advanced the cycle twice");
            helper.assertFalse(nextCycle.players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.ready()),"Consumed readiness survived into a rematch");
            var oldCycle=manager.roomPresence.setReady(actor,new SetRoomReadyPayload(token,true));
            helper.assertTrue(oldCycle.status()==RoomReadyResultPayload.Status.CONTEXT_CHANGED,"Old-cycle readiness was not explicitly rejected");
            token=nextCycle.readyToken();
            manager.roomPresence().publishReady(actor,new SetRoomReadyPayload(token,true));
            var changedRules = await(manager, manager.setupApplications().apply(actor, command(manager, UUID.randomUUID(), new SetupPatch(null, null, null, null,
                RolePoolOperation.DISABLE_ALL, List.of(), false, List.of()))));
            helper.assertTrue(changedRules.status() == Status.APPLIED, "Changed rules were not committed");
            manager.roomPresence().publishReady(actor, new SetRoomReadyPayload(token, true));
            helper.assertFalse(manager.roomPresence.view(actor).players().stream().anyMatch(p -> p.playerId().equals(actor.getUUID()) && p.ready()),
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

    private static ApplySetupPayload command(GameManager manager, UUID operation, SetupPatch patch) {
        return new ApplySetupPayload(manager.roomEpoch(), operation, manager.configuration.waitingConfigRevision(),
            manager.roomPresence.editorRevision(), manager.roomPresence.rosterRevision(), patch);
    }

    private static SetupApplyResultPayload await(GameManager manager, java.util.concurrent.CompletableFuture<SetupApplyResultPayload> result) {
        // Only the test drives completion synchronously. Production consumes storage from recovery ticks.
        SetupPersistenceTestFixture.await(manager, result::isDone);
        return result.join();
    }
}

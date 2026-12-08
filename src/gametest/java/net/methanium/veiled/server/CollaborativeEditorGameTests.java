package net.methanium.veiled.server;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.diagnostic.FailureCauses;

import java.util.UUID;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.fixtures.OperatorElevation;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import net.minecraft.world.level.levelgen.structure.templatesystem.BlockMatchTest;

public final class CollaborativeEditorGameTests {
    @GameTest(maxTicks = 50000)
    public void terrainCaptureRejectsTrackedWorldEdits(GameTestHelper helper) {
        withEditors(helper, editors -> {
            var operator = new OperatorElevation();
            var manager = editors.manager();
            var editor = editors.editor();
            operator.grant(manager.server, editor);
            var before = manager.mapAdmin.status(editor.getUUID());
            manager.mapAdmin.applyAction(editor, before.sessionId(), before.draftRevision(), new MapEditorAction.CreateMap());
            var document = manager.mapAdmin.status(editor.getUUID());
            var worker = new WorldIoExecutor();
            var action = new MapEditorAction.PaintMapTerrain("base", List.of(new PixelSpan(256, 256, 16, 0xFFFFFFFF)));
            var result = manager.mapAdmin.transformCartography(editor, document.sessionId(), document.draftRevision(), action, worker);
            manager.mapAdmin.advanceWorldValidation(new WorldWorkBudget(() -> 0L, 1, 1, 1));
            helper.assertFalse(result.isDone(), "The terrain capture must still own its unfinished probes");

            var runtime = editors.runtime();
            long geometry = manager.editorRuntimes.geometryRevision(runtime);
            var point = BlockPos.containing(editors.spawn().x() + 1, editors.spawn().y(), editors.spawn().z());
            helper.assertTrue(runtime.level().setBlockAndUpdate(point, Blocks.DIAMOND_BLOCK.defaultBlockState()),
                "The world edit must succeed");
            helper.assertTrue(manager.editorRuntimes.geometryRevision(runtime) > geometry, "The color input revision must change");

            return rejectTerrainCapture(helper, editors, result, document.draftRevision()).thenCompose(ignored -> {
                var level = runtime.level();
                for (var block : BlockPos.betweenClosed(point.offset(-4, -4, -4), point.offset(4, 4, 4)))
                    level.setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
                var bulk = manager.mapAdmin.transformCartography(editor, document.sessionId(), document.draftRevision(), action, worker);
                long beforeFeature = manager.editorRuntimes.geometryRevision(runtime);
                var ore = new OreFeature(new BlockMatchTest(Blocks.STONE), Blocks.GOLD_BLOCK.defaultBlockState(), 16);
                helper.assertTrue(ore.place(level, level.getChunkSource().getGenerator(), RandomSource.create(1234L), point),
                    "The live ore feature must replace at least one block");
                helper.assertTrue(manager.editorRuntimes.geometryRevision(runtime) > beforeFeature,
                    "Direct chunk-section writes must also advance the terrain revision");
                return rejectTerrainCapture(helper, editors, bulk, document.draftRevision());
            }).whenComplete((ignored, failure) -> {
                worker.close();
                operator.restore(manager.server);
            });
        });
    }

    private static CompletableFuture<Void> rejectTerrainCapture(GameTestHelper helper, EditorPair editors,
            CompletableFuture<?> result, long revision) {
        return result.handle((commit, failure) -> {
            helper.assertTrue(failure != null && "error.veiled.map.editor_action_stale".equals(FailureCauses.unwrap(failure).getMessage()),
                "A world change must invalidate the capture: " + failure);
            var unchanged = editors.manager().mapAdmin.status(editors.editor().getUUID());
            helper.assertTrue(unchanged.draftRevision() == revision
                && unchanged.definition().cartography().page("base").drawing().pixels().tiles().isEmpty(),
                "A stale capture must not paint the canvas");
            return null;
        });
    }

    @GameTest(maxTicks = 50000)
    public void draftExitKeepsOtherEditorAndReopensWorldCheckpoint(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var first = helper.makeMockServerPlayerInLevel();
        var second = helper.makeMockServerPlayerInLevel();
        String id = "collaboration_" + UUID.randomUUID().toString().replace("-", "");
        manager.worldHost.createNewEditorWorldAsync(id, UUID.randomUUID(), 3)
            .thenCompose(runtime -> manager.worldHost.prepareEditorWorld(runtime).thenApply(ignored -> runtime))
            .whenCompleteAsync((runtime, failure) -> {
                if (failure != null) { helper.fail("Preparation failed: " + failure); return; }
                try {
                    var spawn = manager.worldHost.finishNewEditorWorld(runtime);
                    manager.editorRuntimes.bind(first.getUUID(), runtime);
                    manager.mapAdmin.create(first, id, id, new CircularPlayArea(spawn.x(), spawn.z(), 3), spawn);
                    manager.editorRuntimes.bind(second.getUUID(), runtime);
                    manager.mapAdmin.edit(second, id);
                    MinecraftPlayerAdapter.teleport(first, runtime.level(), spawn);
                    MinecraftPlayerAdapter.teleport(second, runtime.level(), spawn);
                    var before = manager.mapAdmin.status(second.getUUID());
                    helper.assertFalse(before.sessionId().equals(manager.mapAdmin.status(first.getUUID()).sessionId()), "Attachments need distinct tokens");
                    manager.mapAdmin.setDisplayName(first, "Shared checkpoint");
                    helper.assertTrue(manager.mapAdmin.status(second.getUUID()).definition().displayName().equals("Shared checkpoint"), "Both editors need shared metadata");
                    try {
                        manager.mapAdmin.applyAction(second, before.sessionId(), before.draftRevision(), new MapEditorAction.SetDisplayName("Stale"));
                        helper.fail("Stale action was accepted");
                    } catch (VeiledOperationException expected) {}
                    BlockPos marker = BlockPos.containing(spawn.x() + 1, spawn.y(), spawn.z());
                    long revision = manager.editorRuntimes.worldRevision(second.getUUID());
                    runtime.level().setBlockAndUpdate(marker, Blocks.GOLD_BLOCK.defaultBlockState());
                    helper.assertTrue(manager.editorRuntimes.worldRevision(first.getUUID()) > revision, "Actual block writes must increment the shared revision");
                    var saving = manager.mapOperations().saveDraftAndExitMapEditor(first);
                    helper.assertFalse(runtime.level().setBlockAndUpdate(marker, Blocks.DIAMOND_BLOCK.defaultBlockState()), "Snapshot lock must reject block changes");
                    saving.whenCompleteAsync((ignored, saveFailure) -> {
                        try {
                            if (saveFailure != null) { helper.fail("Draft checkpoint failed: " + saveFailure); return; }
                            helper.assertFalse(manager.mapAdmin.hasActiveSession(first.getUUID()), "Draft exit must detach the requester");
                            helper.assertTrue(manager.mapAdmin.hasActiveSession(second.getUUID()), "Draft exit must retain the other editor");
                            helper.assertTrue(manager.editorRuntimes.get(second.getUUID()) == runtime, "The shared runtime must remain loaded");
                            helper.assertFalse(manager.mapAdmin.status(second.getUUID()).dirty(), "Checkpoint must mark metadata and blocks clean");
                            var definition = manager.maps.getDraft(id);
                            helper.assertTrue(definition != null && manager.maps.get(id) == null, "Incomplete draft must remain unpublished");
                            manager.editorWorlds.cancel(second);
                            helper.assertTrue(manager.editorRuntimes.get(second.getUUID()) == null, "Final departure must detach the runtime");
                            helper.startSequence()
                                .thenWaitUntil(() -> helper.assertFalse(manager.editorWorlds.hasDeferredCleanup(), "Editor retirement is pending"))
                                .thenExecute(() -> manager.worldHost.createEditorWorldAsync(definition, UUID.randomUUID())
                                    .whenCompleteAsync((restored, restoreFailure) -> helper.runAfterDelay(1, () -> {
                                        if (restoreFailure != null) { helper.fail("Reopen failed: " + restoreFailure); return; }
                                        var retired = manager.worldHost.retire(restored);
                                        try {
                                            helper.assertTrue(restored.level().getBlockState(marker).is(Blocks.GOLD_BLOCK),
                                                "Reopened draft must restore checkpoint blocks");
                                            helper.assertTrue(definition.displayName().equals("Shared checkpoint"), "Reopened draft must restore metadata");
                                            helper.startSequence().thenWaitUntil(() -> helper.assertTrue(retired.isDone(),
                                                "Reopened editor retirement is pending")).thenSucceed();
                                        } finally {
                                            first.discard();
                                            second.discard();
                                        }
                                    }), helper.getLevel().getServer()));
                        } catch (Throwable error) { helper.fail(String.valueOf(error)); }
                    }, helper.getLevel().getServer());
                } catch (Throwable error) { helper.fail(String.valueOf(error)); }
            }, helper.getLevel().getServer());
    }

    @GameTest(maxTicks = 50000)
    public void ordinaryExitPreservesUntrackedEntityTagsAndCancelDiscardsLaterTags(GameTestHelper helper) {
        withEditors(helper, editors -> {
            var manager = editors.manager();
            var operations = manager.mapOperations();
            var editor = editors.editor();
            var stand = new ArmorStand(editors.runtime().level(), editors.spawn().x() + 1,
                editors.spawn().y(), editors.spawn().z());
            stand.setNoGravity(true);
            stand.addTag("before_checkpoint");
            helper.assertTrue(editors.runtime().level().addFreshEntity(stand), "Could not add the persistent armor stand");
            try {
                operations.exitMapEditor(editor);
                helper.fail("Ordinary Exit accepted known unsaved changes");
            } catch (VeiledOperationException failure) {
                helper.assertTrue(failure.translationKey().orElseThrow().equals("error.veiled.map.editor_unsaved_changes"),
                    "Ordinary Exit did not report known unsaved changes");
            }

            return operations.saveMapDraft(editor).thenComposeAsync(ignored -> {
                long revision = manager.editorRuntimes.worldRevision(editor.getUUID());
                stand.removeTag("before_checkpoint");
                stand.addTag("ordinary_exit");
                helper.assertTrue(manager.editorRuntimes.worldRevision(editor.getUUID()) == revision,
                    "Entity tag changes must bypass tracked writes in this test");
                helper.assertFalse(manager.mapAdmin.status(editor.getUUID()).dirty(), "The editor should appear clean");
                return operations.exitMapEditor(editor);
            }, manager.server).thenComposeAsync(ignored -> {
                var peer = editors.collaborator();
                helper.assertFalse(manager.mapAdmin.hasActiveSession(editor.getUUID()), "Exit did not detach the requester");
                helper.assertTrue(manager.mapAdmin.hasActiveSession(peer.getUUID()), "Exit detached the collaborator");
                helper.assertTrue(manager.editorRuntimes.get(peer.getUUID()) == editors.runtime(),
                    "Exit released the shared editor runtime");
                var saved = manager.maps.getDraft(editors.mapId());
                helper.assertTrue(saved.revision() == 2 && manager.maps.get(editors.mapId()) == null,
                    "Ordinary Exit should persist a draft without publishing a map");

                stand.removeTag("ordinary_exit");
                stand.addTag("cancelled");
                operations.cancelMapEditor(peer);
                var previousRuntimeRetired = new CompletableFuture<Void>();
                helper.startSequence()
                    .thenWaitUntil(() -> helper.assertFalse(manager.editorWorlds.hasDeferredCleanup(), "Waiting for editor runtime retirement"))
                    .thenExecute(() -> previousRuntimeRetired.complete(null));
                return previousRuntimeRetired.thenCompose(nothing -> manager.worldHost.createEditorWorldAsync(saved, UUID.randomUUID()));
            }, manager.server).thenComposeAsync(restored -> verifyRestoredTags(helper, editors, restored, stand), manager.server);
        });
    }

    @GameTest(maxTicks = 50000)
    public void ordinaryExitRetainsEditorOnFailureAndCannotCloseReplacementAttachment(GameTestHelper helper) {
        withEditors(helper, editors -> {
            var manager = editors.manager();
            var editor = editors.editor();
            var runtime = editors.runtime();
            var playerId = editor.getUUID();
            var operations = manager.mapOperations();
            return operations.saveMapDraft(editor).thenComposeAsync(ignored -> {
                var attachmentId = manager.mapAdmin.status(playerId).sessionId();
                var attemptedExit = operations.exitMapEditor(editor);
                helper.assertTrue(EditorWorldMutationTracker.protectedForSave(runtime.level()), "Exit captured without the save guard");
                manager.editorRuntimes.markWorldChanged(runtime);
                return attemptedExit.handleAsync((nothing, failure) -> {
                    var cause = FailureCauses.unwrap(failure);
                    helper.assertTrue(cause instanceof VeiledOperationException rejected && rejected.translationKey()
                            .orElseThrow().equals("error.veiled.map.blocks_changed_save_again"), "Unexpected checkpoint failure: " + cause);
                    helper.assertTrue(manager.mapAdmin.status(playerId).sessionId().equals(attachmentId), "Failed Exit closed the attachment");
                    helper.assertTrue(manager.editorRuntimes.get(playerId) == runtime, "Failed Exit released the runtime");
                    helper.assertFalse(EditorWorldMutationTracker.protectedForSave(runtime.level()), "Failed Exit held the save guard");
                    helper.assertTrue(manager.maps.getDraft(editors.mapId()).revision() == 1, "Failed Exit committed a checkpoint");
                    return null;
                }, manager.server);
            }, manager.server).thenComposeAsync(ignored -> operations.saveMapDraft(editor), manager.server)
                .thenComposeAsync(ignored -> verifyReplacementAttachment(helper, editors), manager.server);
        });
    }

    private static CompletableFuture<Void> verifyReplacementAttachment(GameTestHelper helper, EditorPair editors) {
        var manager = editors.manager();
        var editor = editors.editor();
        var playerId = editor.getUUID();
        var players = manager.server.getPlayerList();
        var exit = manager.mapOperations().exitMapEditor(editor);
        helper.assertFalse(exit.isDone(), "Checkpoint completed before reconnect");
        manager.editorWorlds.deferDisconnected(playerId);
        players.remove(editor);
        var replacement = ObserverTestMatch.player(manager, editor.getGameProfile());
        manager.worldHost.enterLobby(replacement);
        helper.assertFalse(replacement.level() == editors.runtime().level(), "Replacement must attach to a different runtime");
        String recoveryId = editors.mapId() + "_replacement";
        var replacementDraft = new MapDraft(recoveryId, recoveryId, recoveryId,
            new CircularPlayArea(replacement.getX(), replacement.getZ(), 3));
        var otherRuntime = new RuntimeMap(replacementDraft.build(), recoveryId, replacement.level(),
            net.methanium.veiled.infrastructure.world.WorldPurpose.EDIT);
        manager.editorRuntimes.bind(playerId, otherRuntime);
        manager.mapAdmin.create(replacement, replacementDraft);
        var attachment = manager.mapAdmin.status(playerId).sessionId();

        return exit.whenCompleteAsync((ignored, failure) -> {
            try {
                helper.assertTrue(players.getPlayer(playerId) == replacement, "Exit targeted the old connection");
                helper.assertTrue(manager.mapAdmin.status(playerId).sessionId().equals(attachment), "Stale Exit closed the replacement attachment");
                helper.assertTrue(manager.editorRuntimes.get(playerId) == otherRuntime, "Stale Exit released the replacement runtime");
                helper.assertTrue(manager.maps.getDraft(editors.mapId()).revision() == 3, "Stale Exit lost its original checkpoint");
            } finally {
                manager.mapAdmin.cancel(replacement);
                manager.editorRuntimes.remove(playerId, otherRuntime);
                manager.editorRuntimes.released(otherRuntime);
                players.remove(replacement);
                manager.mapOperations().cancelMapEditor(editors.collaborator());
            }
        }, manager.server);
    }

    private static CompletableFuture<Void> verifyRestoredTags(GameTestHelper helper, EditorPair editors,
            RuntimeMap restored, ArmorStand original) {
        var done = new CompletableFuture<Void>();
        var level = restored.level();
        var chunk = original.chunkPosition();
        level.setChunkForced(chunk.x(), chunk.z(), true);
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(level.getEntity(original.getUUID()) != null,
            "Waiting for the checkpointed armor stand")).thenExecute(() -> {
                try {
                    var tags = level.getEntity(original.getUUID()).entityTags();
                    helper.assertTrue(tags.contains("ordinary_exit") && !tags.contains("cancelled") && !tags.contains("before_checkpoint"),
                        "Reopened entity does not match the ordinary Exit checkpoint");
                } catch (RuntimeException failure) {
                    done.completeExceptionally(failure);
                } finally {
                    editors.manager().worldHost.retire(restored).whenComplete((ignored, failure) -> {
                        if (failure == null) done.complete(null);
                        else done.completeExceptionally(failure);
                    });
                }
            });
        return done;
    }

    private static void withEditors(GameTestHelper helper, Function<EditorPair, CompletableFuture<Void>> run) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String mapId = "exit_" + suffix;
        var editor = ObserverTestMatch.player(manager, "Exit" + suffix.substring(0, 8));
        var peer = ObserverTestMatch.player(manager, "Peer" + suffix.substring(0, 8));
        manager.worldHost.createNewEditorWorldAsync(mapId, UUID.randomUUID(), 3)
            .thenCompose(runtime -> manager.worldHost.prepareEditorWorld(runtime).thenApply(ignored -> runtime))
            .thenComposeAsync(runtime -> {
                var spawn = manager.worldHost.finishNewEditorWorld(runtime);
                manager.editorRuntimes.bind(editor.getUUID(), runtime);
                manager.mapAdmin.create(editor, mapId, mapId, new CircularPlayArea(spawn.x(), spawn.z(), 3), spawn);
                manager.editorRuntimes.bind(peer.getUUID(), runtime);
                manager.mapAdmin.edit(peer, mapId);
                MinecraftPlayerAdapter.teleport(editor, runtime.level(), spawn);
                MinecraftPlayerAdapter.teleport(peer, runtime.level(), spawn);
                return run.apply(new EditorPair(manager, runtime, mapId, spawn, editor, peer));
            }, manager.server).whenCompleteAsync((ignored, failure) -> {
                var players = manager.server.getPlayerList();
                if (players.getPlayer(editor.getUUID()) == editor) players.remove(editor);
                players.remove(peer);
                if (failure == null) helper.succeed();
                else helper.fail(String.valueOf(FailureCauses.unwrap(failure)));
            }, manager.server);
    }

    private record EditorPair(GameManager manager, RuntimeMap runtime, String mapId, PositionRegion spawn,
            ServerPlayer editor, ServerPlayer collaborator) {}
}

package net.methanium.veiled.server;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;

import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;

public final class CollaborativeEditorGameTests {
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
}

package net.methanium.veiled.server;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.map.CircularPlayArea;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PlayerSlot;
import net.methanium.veiled.map.PositionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;

public final class AcousticStartupGameTests {
    @GameTest(maxTicks = 50000)
    public void invalidHouseRejectsSessionAndReleasesFailedMatchClone(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        String id = "invalid_acoustic_" + UUID.randomUUID().toString().replace("-", "");
        manager.worldHost.createNewEditorWorldAsync(id, UUID.randomUUID(), 3).thenCompose(editor ->
            manager.worldHost.prepareEditorWorld(editor).thenApply(ignored -> editor))
            .whenComplete((editor, failure) -> helper.runAfterDelay(1, () -> {
                try {
                    if (failure != null) throw new IllegalStateException("Editor preparation failed", failure);
                    var spawn = manager.worldHost.finishNewEditorWorld(editor);
                    var blocked = new PositionRegion(spawn.x(), spawn.y() - 1, spawn.z(), 0, 0, 1);
                    editor.level().setBlockAndUpdate(BlockPos.containing(blocked.x(), blocked.y(), blocked.z()), Blocks.STONE.defaultBlockState());
                    var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                        new CircularPlayArea(spawn.x(), spawn.z(), 3), spawn, List.of(new PlayerSlot(blocked, spawn)), List.of(spawn),
                        net.methanium.veiled.config.GameConfigs.standard(), 1);
                    manager.worldHost.publishEditorWorld(editor, map);
                    manager.worldHost.release(editor);
                    var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create());
                    pending.prepare(manager.worldHost, map, () -> false, helper.getLevel().getServer(), ignored -> {
                        throw new AssertionError("Session was constructed before house validation succeeded");
                    });
                    pending.ready().whenComplete((ignored, preparationFailure) -> helper.runAfterDelay(1, () -> {
                        try {
                            helper.assertTrue(preparationFailure != null, "Solid house anchor must reject preparation");
                            helper.assertTrue(pending.session() == null && manager.session() == null, "Failed preparation must not start a session");
                            helper.assertTrue(pending.runtime() != null, "Cleanup must retain the cloned runtime");
                            var cleanup = manager.shutdown.cleanupFailedStart(pending.matchId(), pending.session(), pending.runtime(),
                                manager.server.getTickCount());
                            if (cleanup != null) throw cleanup;
                            helper.assertTrue(manager.server.getLevel(pending.runtime().level().dimension()) == null,
                                "Failed match clone must be detached and released");
                            helper.assertTrue(manager.shutdown.pendingFailedStartCleanup == null, "Successful rollback must not retain a cleanup entry");
                            helper.succeed();
                        } catch (Throwable error) { helper.fail(error.getMessage()); }
                    }));
                } catch (Throwable error) { helper.fail(error.getMessage()); }
            }));
    }
}

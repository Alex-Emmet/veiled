package net.methanium.veiled.server;
import net.methanium.veiled.server.observer.ObserverPortalCollisionPolicy;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.shapes.CollisionContext;

public final class ObserverPortalCollisionGameTests {
    @GameTest public void sneakingExemptsOnlyPortalsAndRetainsExitUntilClear(GameTestHelper helper) {
        var level = helper.getLevel();
        var manager = ServerRuntime.get(level.getServer());
        var player = ObserverTestMatch.player(manager, "Observer");
        var pos = helper.absolutePos(new BlockPos(1, 2, 1));
        var spawn = new PositionRegion(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0, 1);
        try (var match = new ObserverTestMatch(manager, level, spawn, List.of(java.util.UUID.randomUUID()))) {
            manager.observerLifecycle().observe(player, ObserverMode.NORMAL);
            for (var block : List.of(Blocks.OAK_DOOR, Blocks.IRON_DOOR, Blocks.OAK_TRAPDOOR, Blocks.IRON_TRAPDOOR, Blocks.OAK_FENCE_GATE)) {
                var state = block.defaultBlockState();
                ObserverPortalCollisionPolicy.clear(player);
                player.setShiftKeyDown(false);
                var bounds = state.getCollisionShape(level, pos, CollisionContext.empty()).bounds();
                player.setPos(pos.getX() + bounds.getCenter().x, pos.getY() + bounds.minY, pos.getZ() + bounds.getCenter().z);
                helper.assertFalse(state.getCollisionShape(level, pos, CollisionContext.of(player)).isEmpty(), "Walking must preserve portal collision");
                player.setShiftKeyDown(true);
                helper.assertTrue(state.getCollisionShape(level, pos, CollisionContext.of(player)).isEmpty(), "Sneaking ordinary observers may pass portals");
                player.setShiftKeyDown(false);
                helper.assertTrue(state.getCollisionShape(level, pos, CollisionContext.of(player)).isEmpty(), "Uncrouching while overlapping must permit exit");
                player.setPos(spawn.x() + 2, spawn.y(), spawn.z());
                helper.assertFalse(state.getCollisionShape(level, pos, CollisionContext.of(player)).isEmpty(), "Exemption must end outside the portal");
                player.setPos(spawn.x(), spawn.y(), spawn.z());
            }
            helper.assertTrue(ObserverPortalCollisionPolicy.isPassablePortal(Blocks.IRON_DOOR.defaultBlockState()
                .setValue(net.minecraft.world.level.block.DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER)),
                "Upper door halves must use the same passage classifier");
            helper.assertFalse(ObserverPortalCollisionPolicy.isPassablePortal(Blocks.CHEST.defaultBlockState()),
                "Unlisted containers must not become passable");
            player.setShiftKeyDown(true);
            helper.assertFalse(Blocks.STONE.defaultBlockState().getCollisionShape(level, pos, CollisionContext.of(player)).isEmpty(), "Ordinary solid blocks must stay solid");
            helper.assertFalse(Blocks.OAK_DOOR.defaultBlockState().getValue(net.minecraft.world.level.block.DoorBlock.OPEN), "Phasing cannot open doors");
        } finally { level.getServer().getPlayerList().remove(player); }
        helper.succeed();
    }
}

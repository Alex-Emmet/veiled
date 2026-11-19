package net.methanium.veiled.server;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class ObserverInteractionGameTests {
    @GameTest public void callbacksPickupDropsPushAndPhysicalTriggersAreBlocked(GameTestHelper helper) {
        var level = helper.getLevel();
        var manager = ServerRuntime.get(level.getServer());
        var observer = ObserverTestMatch.player(manager, "Observer");
        var target = ObserverTestMatch.player(manager, "Participant");
        var pos = helper.absolutePos(new BlockPos(1, 2, 1));
        var spawn = new PositionRegion(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0, 1);
        try (var match = new ObserverTestMatch(manager, level, spawn, List.of(target.getUUID()))) {
            manager.observerLifecycle().observe(observer, ObserverMode.NORMAL);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
            helper.assertTrue(net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker().interact(observer, level, InteractionHand.MAIN_HAND, hit) == InteractionResult.FAIL, "Observer cannot use doors, levers or containers");
            helper.assertTrue(net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.invoker().interact(observer, level, InteractionHand.MAIN_HAND, pos, Direction.UP) == InteractionResult.FAIL, "Observer cannot knock");
            helper.assertTrue(net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.invoker().interact(observer, level, InteractionHand.OFF_HAND) == InteractionResult.FAIL, "Observer cannot use unrelated items");
            helper.assertTrue(net.fabricmc.fabric.api.event.player.AttackEntityCallback.EVENT.invoker().interact(observer, level, InteractionHand.MAIN_HAND, target, null) == InteractionResult.FAIL, "Observer cannot attack");
            helper.assertTrue(net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.invoker().interact(observer, level, InteractionHand.MAIN_HAND, target, null) == InteractionResult.FAIL, "Observer cannot interact with entities");
            helper.assertFalse(manager.worldAccess().canModifyWorld(observer), "Observer cannot edit the runtime");
            helper.assertTrue(observer.isIgnoringBlockTriggers(), "Observer must not activate pressure plates or tripwires");
            target.setPos(spawn.x() + 5, spawn.y(), spawn.z());
            var plate = Blocks.OAK_PRESSURE_PLATE.defaultBlockState();
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(pos, plate, 2);
            plate.entityInside(level, pos, observer, net.minecraft.world.entity.InsideBlockEffectApplier.NOOP, true);
            helper.assertFalse(level.getBlockState(pos).getValue(net.minecraft.world.level.block.PressurePlateBlock.POWERED),
                "Ordinary observer must not power a physical pressure plate");
            target.setPos(observer.position());
            plate.entityInside(level, pos, target, net.minecraft.world.entity.InsideBlockEffectApplier.NOOP, true);
            helper.assertTrue(level.getBlockState(pos).getValue(net.minecraft.world.level.block.PressurePlateBlock.POWERED),
                "Participant pressure-plate behavior must remain unchanged");
            helper.assertFalse(observer.canBeHitByProjectile(), "Projectiles pass through observers");
            helper.assertFalse(observer.startRiding(target, true, false), "Forced vehicle attachment is denied");
            helper.assertTrue(observer.drop(new ItemStack(Items.STONE), false, net.minecraft.util.Prediction.SERVER_ONLY) == null, "Inventory drop cannot create an item entity");
            target.setPos(observer.getX() + .1, observer.getY(), observer.getZ());
            target.setDeltaMovement(Vec3.ZERO);
            observer.setDeltaMovement(Vec3.ZERO);
            target.push(observer);
            observer.push(target);
            helper.assertTrue(target.getDeltaMovement().equals(Vec3.ZERO) && observer.getDeltaMovement().equals(Vec3.ZERO), "Observer must neither push nor be pushed");
            for (var block : List.of(Blocks.OAK_DOOR, Blocks.IRON_DOOR, Blocks.OAK_TRAPDOOR,
                    Blocks.IRON_TRAPDOOR, Blocks.OAK_FENCE_GATE)) {
                level.setBlock(pos, block.defaultBlockState(), 2);
                var before = level.getBlockState(pos);
                var result = observer.gameMode.useItemOn(observer, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
                helper.assertTrue(result == InteractionResult.FAIL, "Observer barrier use remains denied");
                helper.assertTrue(level.getBlockState(pos).equals(before), "Passage feedback must not change the barrier");
            }
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            helper.assertFalse(observer.gameMode.destroyBlock(pos), "Server game-mode operation must independently reject edits");
        } finally {
            level.getServer().getPlayerList().remove(observer);
            level.getServer().getPlayerList().remove(target);
        }
        helper.succeed();
    }
}

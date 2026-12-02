package net.methanium.veiled.server;

import net.methanium.veiled.connection.JoinState;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.connection.*;

import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.block.VeiledBlocks;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class EditorAuthorizationGameTests {
    @GameTest(maxTicks = 50000)
    public void editorCanPlaceAndBreakNormalBlocksAndRoomBorders(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.CREATIVE);
        manager.waitingRoster.setState(player.getUUID(), "EditorProbe", JoinState.EXPLICIT_YES);
        helper.assertFalse(manager.worldAccess().canModifyWorld(player), "Creative waiting participants must not edit the lobby");
        String id = "acoustic_editor_" + UUID.randomUUID().toString().replace("-", "");
        manager.worldHost.createNewEditorWorldAsync(id, player.getUUID(), 3).thenCompose(runtime ->
            manager.worldHost.prepareEditorWorld(runtime).thenApply(ignored -> runtime))
            .whenComplete((runtime, failure) -> helper.runAfterDelay(1, () -> {
                if (failure != null) { helper.fail("Editor preparation failed: " + failure); return; }
                try { checkEditor(helper, manager, player, id, runtime); }
                catch (Throwable error) { helper.fail(error.getMessage()); }
            }));
    }

    private static void checkEditor(GameTestHelper helper, GameManager manager, ServerPlayer player, String id,
            net.methanium.veiled.map.runtime.RuntimeMap runtime) {
        var spawn = manager.worldHost.finishNewEditorWorld(runtime);
        player.setGameMode(GameType.CREATIVE);
        manager.editorRuntimes.bind(player.getUUID(), runtime);
        try {
            manager.mapAdmin.create(player, id, id, new CircularPlayArea(spawn.x(), spawn.z(), 3), spawn);
            helper.assertFalse(manager.worldAccess().canModifyEditorWorld(player), "An editor session outside its world must not authorize editing");
            helper.assertTrue(manager.worldAccess().inventoryRestricted(player), "An editor outside its world remains restricted");
            MinecraftPlayerAdapter.teleport(player, runtime.level(), spawn);
            manager.editorRuntimes.remove(player.getUUID());
            manager.editorRuntimes.bind(player.getUUID(), new net.methanium.veiled.map.runtime.RuntimeMap(runtime.definition(), runtime.runtimeId(),
                runtime.level(), net.methanium.veiled.infrastructure.world.WorldPurpose.MATCH));
            helper.assertFalse(manager.worldAccess().canModifyEditorWorld(player), "A match runtime must never authorize editor changes");
            manager.editorRuntimes.remove(player.getUUID());
            manager.editorRuntimes.bind(player.getUUID(), runtime);
            helper.assertTrue(manager.worldAccess().canModifyEditorWorld(player), "The owning editor must be authorized");
            helper.assertTrue(manager.worldAccess().canModifyWorld(player), "The owning editor must be able to break blocks");
            helper.assertFalse(manager.worldAccess().inventoryRestricted(player), "The editor build inventory must be exempt");
            player.setPos(spawn.x() + 2, spawn.y(), spawn.z() + 2);
            BlockPos floor = BlockPos.containing(spawn.x(), spawn.y() - 1, spawn.z());
            runtime.level().setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
            placeAndBreak(helper, player, floor, Blocks.GOLD_BLOCK);
            placeAndBreak(helper, player, floor, VeiledBlocks.ROOM_BORDER);
            manager.mapAdmin.cancel(player);
            helper.assertFalse(manager.worldAccess().canModifyEditorWorld(player), "A runtime without an active editor session must not authorize editing");
            manager.editorRuntimes.remove(player.getUUID());
            helper.assertFalse(manager.worldAccess().canModifyEditorWorld(player), "A closed editor session must lose authorization");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeiledBlocks.ROOM_BORDER.asItem()));
            player.gameMode.useItemOn(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(floor).add(0, 0.5, 0), Direction.UP, floor, false));
            helper.assertTrue(player.level().getBlockState(floor.above()).isAir(), "Room-border placement outside an editor must be rejected");
            var map = new net.methanium.veiled.map.model.MapDefinition(net.methanium.veiled.map.model.MapDefinition.CURRENT_SCHEMA,
                id, id, id, new CircularPlayArea(spawn.x(), spawn.z(), 3), spawn,
                java.util.List.of(new net.methanium.veiled.map.model.position.PlayerSlot(spawn, spawn)), java.util.List.of(spawn),
                net.methanium.veiled.config.model.GameConfigs.standard(), 1);
            var topology = net.methanium.veiled.game.session.state.AcousticSessionFixture.emptyTopology();
            var matchWorld = new net.methanium.veiled.map.runtime.RuntimeMap(map, runtime.runtimeId(), runtime.level(), net.methanium.veiled.infrastructure.world.WorldPurpose.MATCH);
            var prepared = new net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime(matchWorld,
                new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime(runtime.level(), topology),
                new net.methanium.veiled.position.RuntimePositionPlan(java.util.Map.of(0, new net.methanium.veiled.spatial.geometry.AcousticRoomId(0))));
            var roster = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
                new net.methanium.veiled.game.content.role.roster.model.RosterCounts(1, 0, 0, 0), manager.content.roles().keySet().stream()
                    .filter(roleId -> !java.util.Set.of("hitman", "hunter", "devourer", "scythe", "plaguebearer",
                        "martyr", "demagogue", "provocateur", "prosecutor", "turncoat", "heretic").contains(roleId))
                    .collect(java.util.stream.Collectors.toUnmodifiableSet()));
            var session = manager.sessions.create(net.methanium.veiled.game.session.state.MatchId.create(), map.gameDefaults(), roster,
                java.util.List.of(player.getUUID()), java.util.Set.of(player.getUUID()), java.util.Map.of(player.getUUID(), "EditorProbe"),
                prepared, new net.methanium.veiled.game.content.role.roster.model.RoleRoster(java.util.Map.of(), java.util.List.of(), roster.publicCounts()),
                net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 1);
            manager.matchRuntime.replaceForFixture(new net.methanium.veiled.server.lifecycle.ActiveMatch(session, prepared));
            try {
                helper.assertFalse(manager.worldAccess().canModifyWorld(player), "Creative match participants must not edit worlds");
                helper.assertTrue(manager.worldAccess().inventoryRestricted(player), "Match participants must have restricted inventories");
                player.level().setBlockAndUpdate(floor.above(), Blocks.GOLD_BLOCK.defaultBlockState());
                helper.assertFalse(player.gameMode.destroyBlock(floor.above()), "A Creative match participant must not break blocks");
            } finally {
                manager.matchRuntime.replaceForFixture(null);
            }
        } finally {
            MinecraftPlayerAdapter.teleport(player, helper.getLevel(), new PositionRegion(
                helper.absolutePos(BlockPos.ZERO).getX(), helper.absolutePos(BlockPos.ZERO).getY(),
                helper.absolutePos(BlockPos.ZERO).getZ(), 0, 0, 1));
            manager.mapAdmin.cancel(player);
            manager.editorRuntimes.remove(player.getUUID());
            manager.waitingRoster.setState(player.getUUID(), "EditorProbe", JoinState.EXPLICIT_NO);
            helper.assertTrue(manager.worldAccess().canModifyWorld(player), "Nonparticipants must retain vanilla world-edit permissions");
            manager.worldHost.release(runtime);
            player.discard();
        }
        helper.succeed();
    }

    private static void placeAndBreak(GameTestHelper helper, ServerPlayer player, BlockPos floor, Block block) {
        var stack = new ItemStack(block.asItem());
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        player.gameMode.useItemOn(player, player.level(), stack, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(floor).add(0, 0.5, 0), Direction.UP, floor, false));
        helper.assertTrue(player.level().getBlockState(floor.above()).is(block), "Block placement did not reach the server: " + block);
        helper.assertTrue(player.gameMode.destroyBlock(floor.above()), "Block breaking was rejected: " + block);
        helper.assertTrue(player.level().getBlockState(floor.above()).isAir(), "Broken block remained in the editor: " + block);
    }
}

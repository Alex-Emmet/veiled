package net.methanium.veiled.server;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.acoustic.*;
import net.methanium.veiled.acoustic.access.*;
import net.methanium.veiled.game.MatchPhase;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class PortalStateGameTests {
    @GameTest public void trapdoorsAndGatesRetainPublishedGeometryAgainstRedstone(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 3, 2));
        for (var block : List.of(Blocks.OAK_TRAPDOOR, Blocks.IRON_TRAPDOOR, Blocks.OAK_FENCE_GATE)) {
            for (var face : Direction.values()) {
                if (block == Blocks.OAK_FENCE_GATE && face.getAxis().isVertical()) continue;
                for (boolean water : List.of(false, true)) {
                    if (water && block == Blocks.OAK_FENCE_GATE) continue;
                    var published = block.defaultBlockState();
                    if (block != Blocks.OAK_FENCE_GATE) published = TrapdoorGeometry.boundaryState(
                        published.setValue(BlockStateProperties.WATERLOGGED, water), face);
                    else published = published.setValue(BlockStateProperties.HORIZONTAL_FACING, face);
                    var portal = PortalDescriptor.capture(pos, published);
                    var grid = new AcousticGrid(pos.getX() - 1, pos.getX() + 1, pos.getY() - 1, pos.getY() + 1,
                        pos.getZ() - 1, pos.getZ() + 1);
                    // Snapshot compilation keeps surrounding air independent of the live redstone fixture.
                    var cells = new net.minecraft.world.level.block.state.BlockState[grid.cellCount()];
                    java.util.Arrays.fill(cells, Blocks.STONE.defaultBlockState());
                    cells[grid.index(pos)] = published;
                    cells[grid.index(pos.relative(face))] = water ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
                    cells[grid.index(pos.relative(face.getOpposite()))] = water ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
                    var anchor = new net.methanium.veiled.map.PositionRegion(pos.getX(), pos.getY(), pos.getZ(), 0, 0, 1);
                    var map = new net.methanium.veiled.map.MapDefinition(net.methanium.veiled.map.MapDefinition.CURRENT_SCHEMA,
                        "portal-states", "Portal states", "test", new net.methanium.veiled.map.CircularPlayArea(pos.getX(), pos.getZ(), 10),
                        anchor, List.of(), List.of(anchor), net.methanium.veiled.config.GameConfigs.standard(), 1);
                    var topology = AcousticTopologyCompiler.compile(map, grid, Map.of(), cells);
                    var ownership = new RoomOwnership(Map.of(topology.nightRooms().roomAt(pos), UUID.randomUUID()));
                    var changed = published.cycle(BlockStateProperties.OPEN);
                    if (block != Blocks.OAK_FENCE_GATE) changed = changed.cycle(BlockStateProperties.WATERLOGGED);
                    level.setBlock(pos, changed, 2);
                    var controller = new MatchPortalStateController(level, topology, ownership);
                    try {
                        controller.synchronize(MatchPhase.NIGHT_SELECTION);
                        var locked = level.getBlockState(pos);
                        if (block == Blocks.OAK_FENCE_GATE) helper.assertFalse(locked.getValue(BlockStateProperties.OPEN), "Night closes gates");
                        else {
                            helper.assertTrue(TrapdoorGeometry.blockedFace(locked) == face, "Night restores published trapdoor plate " + face);
                            helper.assertTrue(TrapdoorGeometry.medium(locked) == portal.medium(), "Night preserves waterlogging");
                        }
                        level.setBlockAndUpdate(pos.east(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                        helper.assertTrue(level.getBlockState(pos).equals(locked), "Redstone cannot alter locked " + block + " " + face);
                        helper.assertFalse(level.setBlock(pos, locked.cycle(BlockStateProperties.OPEN), 2), "External updates cannot rotate a locked plate");
                        controller.synchronize(MatchPhase.NIGHT_RESOLUTION);
                        helper.assertTrue(controller.isNightLocked(pos), "Locks persist through resolution");
                        controller.synchronize(MatchPhase.FREE_DAY);
                        helper.assertTrue(level.getBlockState(pos).equals(locked), "Morning retains physical state");
                        helper.assertTrue(level.setBlock(pos, locked.cycle(BlockStateProperties.OPEN), 2), "Morning permits state changes");
                    } finally {
                        controller.release();
                        level.setBlock(pos.east(), Blocks.AIR.defaultBlockState(), 2);
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                    }
                }
            }
        }
        helper.succeed();
    }
}

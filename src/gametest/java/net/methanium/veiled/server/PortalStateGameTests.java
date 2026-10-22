package net.methanium.veiled.server;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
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
    @GameTest public void missingExteriorRejectsControllerWithoutRegisteringLocks(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        var gate = Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        var grid = new AcousticGrid(pos.getX() - 1, pos.getX(), pos.getY(), pos.getY(), pos.getZ(), pos.getZ());
        var house = new net.methanium.veiled.map.PositionRegion(pos.getX() - 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0, 1);
        var map = new net.methanium.veiled.map.MapDefinition(net.methanium.veiled.map.MapDefinition.CURRENT_SCHEMA,
            "missing-exterior", "Missing exterior", "test", new net.methanium.veiled.map.CircularPlayArea(pos.getX(), pos.getZ(), 10),
            house, List.of(new net.methanium.veiled.map.PlayerSlot(house, house)), List.of(house),
            net.methanium.veiled.config.GameConfigs.standard(), 1);
        try {
            AcousticTopologyCompiler.compile(map, grid, Map.of(),
                new net.minecraft.world.level.block.state.BlockState[]{Blocks.AIR.defaultBlockState(), gate});
            throw new AssertionError("Owned entrance without an exterior must not compile");
        } catch (net.methanium.veiled.map.validation.MapCompilationException expected) {
            helper.assertTrue(expected.issues().getFirst().code().equals("map.acoustic.unresolved_entrance_axis"),
                "Compiler reports unresolved owned entrance geometry");
            helper.succeed();
        }
        return;
    }

    @GameTest public void bothDoorHalvesNormalizeBeforeMatchAndNeverRotate(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        for (var facing : List.of(Direction.EAST, Direction.WEST)) {
            for (var hinge : net.minecraft.world.level.block.state.properties.DoorHingeSide.values()) {
                var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING, facing)
                    .setValue(net.minecraft.world.level.block.DoorBlock.HINGE, hinge).setValue(BlockStateProperties.OPEN, true);
                var upper = lower.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                    net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
                var grid = new AcousticGrid(pos.getX() - 2, pos.getX() + 2, pos.getY() - 1, pos.getY() + 2,
                    pos.getZ() - 1, pos.getZ() + 1);
                var cells = new net.minecraft.world.level.block.state.BlockState[grid.cellCount()];
                java.util.Arrays.fill(cells, Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 1; y++) {
                    cells[grid.index(pos.west().above(y))] = Blocks.AIR.defaultBlockState();
                    cells[grid.index(pos.east().above(y))] = Blocks.AIR.defaultBlockState();
                    cells[grid.index(pos.above(y))] = y == 0 ? lower : upper;
                }
                var inside = pos.west();
                var house = new net.methanium.veiled.map.PositionRegion(inside.getX(), inside.getY(), inside.getZ(), 0, 0, 1);
                var map = new net.methanium.veiled.map.MapDefinition(net.methanium.veiled.map.MapDefinition.CURRENT_SCHEMA,
                    "door-collision", "Door collision", "test", new net.methanium.veiled.map.CircularPlayArea(pos.getX(), pos.getZ(), 10),
                    house, List.of(new net.methanium.veiled.map.PlayerSlot(house, house)), List.of(house),
                    net.methanium.veiled.config.GameConfigs.standard(), 1);
                var topology = AcousticTopologyCompiler.compile(map, grid, Map.of(), cells);
                level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(pos, lower, 2);
                level.setBlock(pos.above(), upper, 2);
                var houseRoom = topology.nightRooms().roomAt(inside);
                var ownedRooms = Set.of(houseRoom);
                new MatchPortalGeometryPreparer().normalize(level, topology, ownedRooms);
                var preparedFacing = level.getBlockState(pos).getValue(net.minecraft.world.level.block.DoorBlock.FACING);
                var ownership = new RoomOwnership(Map.of(houseRoom, UUID.randomUUID()));
                var controller = new MatchPortalStateController(level, topology, ownership, ownedRooms);
                try {
                    controller.synchronize(MatchPhase.NIGHT_SELECTION);
                    for (var cell : List.of(pos, pos.above())) {
                        var state = level.getBlockState(cell);
                        var shape = state.getCollisionShape(level, cell).bounds();
                        helper.assertTrue(topology.portalAt(cell).referenceFace() == Direction.EAST && shape.minX == 13.0 / 16
                            && shape.maxX == 1.0, "Door collision plate must lie on the published east face for " + facing);
                        helper.assertTrue(state.getValue(net.minecraft.world.level.block.DoorBlock.FACING) == preparedFacing,
                            "Normalization preserves facing through night");
                        helper.assertTrue(state.getValue(net.minecraft.world.level.block.DoorBlock.HINGE) == hinge, "Night retains the hinge");
                    }
                    helper.assertTrue(level.getBlockState(pos).getValue(net.minecraft.world.level.block.DoorBlock.FACING)
                        == level.getBlockState(pos.above()).getValue(net.minecraft.world.level.block.DoorBlock.FACING), "Door halves share physical facing");
                    controller.synchronize(MatchPhase.MORNING);
                    for (var cell : List.of(pos, pos.above())) {
                        helper.assertTrue(level.getBlockState(cell).getValue(net.minecraft.world.level.block.DoorBlock.FACING) == preparedFacing,
                            "Morning preserves normalized facing");
                        helper.assertFalse(level.getBlockState(cell).getValue(BlockStateProperties.OPEN), "Morning keeps the door closed");
                    }
                    controller.synchronize(MatchPhase.NIGHT_SELECTION);
                } finally {
                    controller.release();
                }
                helper.assertFalse(MatchPortalStateController.isNightLocked(level, pos), "Release removes world lock registration");
                helper.assertTrue(level.getBlockState(pos).getValue(net.minecraft.world.level.block.DoorBlock.FACING) == preparedFacing,
                    "Release preserves normalized facing");
                helper.assertTrue(level.setBlock(pos, lower, 2), "Release leaves no stale state interception");
            }
        }
        helper.succeed();
    }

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
                        helper.assertFalse(level.setBlock(pos, locked.cycle(BlockStateProperties.OPEN), 2), "Free day rejects untrusted changes");
                        controller.synchronize(MatchPhase.MEETING);
                        helper.assertTrue(level.setBlock(pos, locked.cycle(BlockStateProperties.OPEN), 2), "Meeting permits ordinary state changes");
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

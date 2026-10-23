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
    @GameTest public void fenceGateNeedsNoExteriorAndDoesNotRegisterLocks(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        var gate = Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        var grid = new AcousticGrid(pos.getX() - 1, pos.getX(), pos.getY(), pos.getY(), pos.getZ(), pos.getZ());
        var house = new net.methanium.veiled.map.PositionRegion(pos.getX() - 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0, 1);
        var map = new net.methanium.veiled.map.MapDefinition(net.methanium.veiled.map.MapDefinition.CURRENT_SCHEMA,
            "missing-exterior", "Missing exterior", "test", new net.methanium.veiled.map.CircularPlayArea(pos.getX(), pos.getZ(), 10),
            house, List.of(new net.methanium.veiled.map.PlayerSlot(house, house)), List.of(house),
            net.methanium.veiled.config.GameConfigs.standard(), 1);
        var topology = AcousticTopologyCompiler.compile(map, grid, Map.of(),
            new net.minecraft.world.level.block.state.BlockState[]{Blocks.AIR.defaultBlockState(), gate});
        helper.assertTrue(topology.typeAt(pos) == AcousticCellType.AIR && topology.portals().isEmpty(),
            "Fence gates are transparent and have no portal dependency");
        helper.assertTrue(topology.nightRooms().roomAt(pos).equals(topology.nightRooms().roomAt(pos.west())),
            "Fence gate does not divide the acoustic room");
        helper.assertFalse(MatchPortalStateController.isNightLocked(level, pos), "Fence gates do not register locks");
        helper.succeed();
    }

    @GameTest public void bothDoorHalvesKeepEditorFacingAcrossMatchPhases(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        for (var block : List.of(Blocks.OAK_DOOR, Blocks.IRON_DOOR)) for (var facing : List.of(Direction.EAST, Direction.WEST)) {
            for (var hinge : net.minecraft.world.level.block.state.properties.DoorHingeSide.values()) {
                var lower = block.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING, facing)
                    .setValue(net.minecraft.world.level.block.DoorBlock.HINGE, hinge).setValue(BlockStateProperties.OPEN, true)
                    .setValue(BlockStateProperties.POWERED, true);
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
                var originalLower = level.getBlockState(pos);
                var originalUpper = level.getBlockState(pos.above());
                new MatchPortalGeometryValidator().validate(level, topology, ownedRooms);
                helper.assertTrue(level.getBlockState(pos).equals(originalLower), "Preparation changed the lower door");
                helper.assertTrue(level.getBlockState(pos.above()).equals(originalUpper), "Preparation changed the upper door");
                var originalClosedFace = DoorGeometry.blockedFace(originalLower.setValue(BlockStateProperties.OPEN, false));
                var ownership = new RoomOwnership(Map.of(houseRoom, UUID.randomUUID()));
                var controller = new MatchPortalStateController(level, topology, ownership, ownedRooms);
                try {
                    for (var phase : List.of(MatchPhase.NIGHT_SELECTION, MatchPhase.NIGHT_RESOLUTION, MatchPhase.MORNING)) {
                        controller.synchronize(phase);
                        for (var cell : List.of(pos, pos.above())) {
                            var state = level.getBlockState(cell);
                            helper.assertTrue(DoorGeometry.blockedFace(state) == originalClosedFace, phase + " changed the collision face");
                            helper.assertTrue(state.getValue(net.minecraft.world.level.block.DoorBlock.FACING) == facing,
                                phase + " rotated the door");
                            helper.assertTrue(state.getValue(net.minecraft.world.level.block.DoorBlock.HINGE) == hinge, phase + " changed the hinge");
                            helper.assertFalse(state.getValue(BlockStateProperties.OPEN), phase + " must keep the door closed");
                            helper.assertFalse(state.getValue(BlockStateProperties.POWERED), phase + " must clear power");
                            var original = cell.equals(pos) ? originalLower : originalUpper;
                            helper.assertTrue(state.equals(original.setValue(BlockStateProperties.OPEN, false)
                                .setValue(BlockStateProperties.POWERED, false)), phase + " changed other door properties");
                        }
                        helper.assertTrue(level.getBlockState(pos).getValue(net.minecraft.world.level.block.DoorBlock.FACING)
                            == level.getBlockState(pos.above()).getValue(net.minecraft.world.level.block.DoorBlock.FACING), "Door halves share physical facing");
                    }
                    controller.synchronize(MatchPhase.NIGHT_SELECTION);
                    controller.synchronize(MatchPhase.MORNING);
                    // Model a recorded maintenance deletion without weakening production lock writes.
                    for (var cell : List.of(pos, pos.above())) {
                        MatchPortalStateController.administrativeChange(level, cell);
                        level.getChunkAt(cell).setBlockState(cell, Blocks.AIR.defaultBlockState(), 2);
                    }
                    var nightRooms = topology.nightRooms();
                    controller.synchronize(MatchPhase.NIGHT_SELECTION);
                    helper.assertTrue(level.getBlockState(pos).getBlock() == block
                        && level.getBlockState(pos.above()).getBlock() == block,
                        "Night must restore a deleted administrative boundary instead of crashing the match");
                    helper.assertTrue(topology.nightRooms() == nightRooms, "Maintenance cannot rewrite published night rooms");
                } finally {
                    controller.release();
                }
                helper.assertFalse(MatchPortalStateController.isNightLocked(level, pos), "Release removes world lock registration");
                for (var cell : List.of(pos, pos.above())) {
                    var original = cell.equals(pos) ? originalLower : originalUpper;
                    helper.assertTrue(level.getBlockState(cell).equals(original.setValue(BlockStateProperties.OPEN, false)
                        .setValue(BlockStateProperties.POWERED, false)), "Release changed door properties");
                }
                helper.assertTrue(level.setBlock(pos, lower, 2), "Release leaves no stale state interception");
            }
        }
        helper.succeed();
    }

    @GameTest public void incompatibleRuntimeDoorFailsValidationWithoutMutation(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        var grid = new AcousticGrid(pos.getX() - 2, pos.getX() + 2, pos.getY() - 1, pos.getY() + 2,
            pos.getZ() - 1, pos.getZ() + 1);
        var cells = new net.minecraft.world.level.block.state.BlockState[grid.cellCount()];
        java.util.Arrays.fill(cells, Blocks.STONE.defaultBlockState());
        var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        for (int y = 0; y <= 1; y++) {
            cells[grid.index(pos.west().above(y))] = Blocks.AIR.defaultBlockState();
            cells[grid.index(pos.east().above(y))] = Blocks.AIR.defaultBlockState();
            cells[grid.index(pos.above(y))] = lower.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                y == 0 ? net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER
                    : net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
        }
        var house = new net.methanium.veiled.map.PositionRegion(pos.getX() - 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0, 1);
        var map = new net.methanium.veiled.map.MapDefinition(net.methanium.veiled.map.MapDefinition.CURRENT_SCHEMA,
            "runtime-door", "Runtime door", "test", new net.methanium.veiled.map.CircularPlayArea(pos.getX(), pos.getZ(), 10),
            house, List.of(new net.methanium.veiled.map.PlayerSlot(house, house)), List.of(house),
            net.methanium.veiled.config.GameConfigs.standard(), 1);
        var topology = AcousticTopologyCompiler.compile(map, grid, Map.of(), cells);
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 2);
        var incompatible = lower.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
        var upper = incompatible.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
            net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
        level.setBlock(pos, incompatible, 2);
        level.setBlock(pos.above(), upper, 2);
        boolean rejected = false;
        try {
            new MatchPortalGeometryValidator().validate(level, topology, Set.of(topology.locateRoom(house)));
        } catch (IllegalStateException expected) {
            rejected = true;
        }
        helper.assertTrue(rejected, "Runtime validation must reject a perpendicular door");
        helper.assertTrue(level.getBlockState(pos).equals(incompatible), "Validation changed the invalid lower door");
        helper.assertTrue(level.getBlockState(pos.above()).equals(upper), "Validation changed the invalid upper door");
        helper.succeed();
    }

    @GameTest public void trapdoorsRetainPublishedGeometryAgainstRedstone(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 3, 2));
        for (var block : List.of(Blocks.OAK_TRAPDOOR, Blocks.IRON_TRAPDOOR)) {
            for (var face : Direction.values()) {
                for (boolean water : List.of(false, true)) {
                    var published = TrapdoorGeometry.boundaryState(
                        block.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, water), face);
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
                    var ownership = new RoomOwnership(Map.of(topology.nightRooms().roomAt(pos.relative(face)), UUID.randomUUID()));
                    var changed = published.cycle(BlockStateProperties.OPEN).cycle(BlockStateProperties.WATERLOGGED);
                    level.setBlock(pos, changed, 2);
                    var controller = new MatchPortalStateController(level, topology, ownership);
                    try {
                        controller.synchronize(MatchPhase.NIGHT_SELECTION);
                        var locked = level.getBlockState(pos);
                        helper.assertTrue(TrapdoorGeometry.blockedFace(locked) == face, "Night restores published trapdoor plate " + face);
                        helper.assertTrue(TrapdoorGeometry.medium(locked) == portal.medium(), "Night preserves waterlogging");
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

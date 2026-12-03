package net.methanium.veiled.infrastructure.acoustic.access;

import net.methanium.veiled.server.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCompiler;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;
import net.methanium.veiled.infrastructure.acoustic.runtime.TrapdoorGeometry;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.infrastructure.acoustic.access.*;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.server.match.MinecraftNavigationWorld;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class PortalStateGameTests {
    @GameTest public void pendingPortalPreparationGuardsWritesAndAdoptsCapturedState(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        var lower = Blocks.OAK_DOOR.defaultBlockState()
            .setValue(net.minecraft.world.level.block.DoorBlock.FACING, Direction.EAST)
            .setValue(BlockStateProperties.POWERED, true);
        var fixture = doorFixture(level, pos, lower, "pending-door", "Pending door");
        var originalLower = fixture.originalLower();
        var originalUpper = fixture.originalUpper();
        var ownedRooms = Set.of(fixture.houseRoom());
        var ownership = new RoomOwnership(Map.of(fixture.houseRoom(), UUID.randomUUID()));
        var controller = MatchPortalStateController.prepare(level, ownership, ownedRooms,
            MatchPortalGeometryValidator.plan(fixture.topology(), ownedRooms));
        try {
            helper.assertTrue(controller.preparationCompleted() == 0, "Preparation must begin without captured cells");
            helper.assertFalse(level.setBlock(pos, originalLower.setValue(BlockStateProperties.OPEN, true), 2),
                "Preparation must immediately deny unauthorized opening");
            helper.assertFalse(controller.prepareStep(1), "One captured half cannot complete a door pair");
            helper.assertTrue(controller.preparationCompleted() == 1, "A preparation step must capture at most one cell");
            helper.assertTrue(controller.prepareStep(1), "The second captured half must finish initial preparation");
            helper.assertTrue(level.getBlockState(pos).equals(originalLower)
                && level.getBlockState(pos.above()).equals(originalUpper), "Initial preparation must not modify either half");

            controller.synchronize(MatchPhase.NIGHT_SELECTION);
            helper.assertFalse(controller.readyForAdoption(), "Night preparation requires physical settlement");
            helper.assertTrue(level.getBlockState(pos).equals(originalLower)
                && level.getBlockState(pos.above()).equals(originalUpper), "Selecting night must defer physical writes");
            helper.assertTrue(controller.prepareStep(1), "One repair unit must settle both captured door halves");
            helper.assertTrue(controller.physicallySettled(pos), "Preparation must verify both door halves");
            for (var cell : List.of(pos, pos.above())) {
                helper.assertFalse(level.getBlockState(cell).getValue(BlockStateProperties.OPEN), "Prepared night door must stay closed");
                helper.assertFalse(level.getBlockState(cell).getValue(BlockStateProperties.POWERED), "Prepared night door must clear power");
            }

            long completed = controller.preparationCompleted();
            controller.adoptPrepared();
            helper.assertTrue(controller.preparationCompleted() == completed && controller.physicallySettled(pos),
                "Adoption must preserve captured state and physical verification");
            helper.assertTrue(MatchPortalStateController.isNightLocked(level, pos), "Adoption must retain the registered controller guard");
        } finally {
            controller.release();
        }
        helper.assertFalse(MatchPortalStateController.isNightLocked(level, pos), "Release must remove the controller guard");
        helper.assertTrue(level.setBlock(pos, level.getBlockState(pos).setValue(BlockStateProperties.OPEN, true), 2),
            "Released preparation must leave no stale write guard");
        helper.succeed();
    }

    @GameTest public void fenceGateNeedsNoExteriorAndDoesNotRegisterLocks(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        var gate = Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        var grid = new AcousticGrid(pos.getX() - 1, pos.getX(), pos.getY(), pos.getY(), pos.getZ(), pos.getZ());
        var house = new net.methanium.veiled.map.model.position.PositionRegion(pos.getX() - 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0, 1);
        var map = new net.methanium.veiled.map.model.MapDefinition(net.methanium.veiled.map.model.MapDefinition.CURRENT_SCHEMA,
            "missing-exterior", "Missing exterior", "test", new net.methanium.veiled.map.model.geometry.CircularPlayArea(pos.getX(), pos.getZ(), 10),
            house, List.of(new net.methanium.veiled.map.model.position.PlayerSlot(house, house)), List.of(house),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1);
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
                var fixture = doorFixture(level, pos, lower, "door-collision", "Door collision");
                var topology = fixture.topology();
                var houseRoom = fixture.houseRoom();
                var ownedRooms = Set.of(houseRoom);
                var originalLower = fixture.originalLower();
                var originalUpper = fixture.originalUpper();
                new MatchPortalGeometryValidator().validate(level, topology, ownedRooms);
                helper.assertTrue(level.getBlockState(pos).equals(originalLower), "Preparation changed the lower door");
                helper.assertTrue(level.getBlockState(pos.above()).equals(originalUpper), "Preparation changed the upper door");
                var originalClosedFace = DoorGeometry.blockedFace(originalLower.setValue(BlockStateProperties.OPEN, false));
                var ownership = new RoomOwnership(Map.of(houseRoom, UUID.randomUUID()));
                var controller = new MatchPortalStateController(level, topology, ownership, ownedRooms);
                try {
                    for (var phase : List.of(MatchPhase.NIGHT_SELECTION, MatchPhase.NIGHT_RESOLUTION, MatchPhase.MORNING)) {
                        controller.synchronize(phase);
                        controller.reconcilePhysicalStates();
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
                    controller.reconcilePhysicalStates();
                    helper.assertTrue(controller.physicallySettled(pos), "Both door halves must verify before settlement");
                    var closed = level.getBlockState(pos);
                    helper.assertFalse(level.setBlock(pos, closed.setValue(BlockStateProperties.OPEN, true), 2),
                        "A denied write must not open the door");
                    helper.assertTrue(controller.physicallySettled(pos), "A denied write must not dirty a settled unit");
                    level.getChunkAt(pos.above()).setBlockState(pos.above(),
                        level.getBlockState(pos.above()).setValue(BlockStateProperties.OPEN, true), 2);
                    MatchPortalStateController.committedChange(level, pos.above());
                    helper.assertFalse(controller.physicallySettled(pos), "An upper-half change must dirty the whole door");
                    controller.reconcilePhysicalStates();
                    helper.assertTrue(controller.physicallySettled(pos), "Repair must verify the complete door pair");
                    helper.assertFalse(level.getBlockState(pos.above()).getValue(BlockStateProperties.OPEN), "Repair left the upper half open");
                    controller.synchronize(MatchPhase.MORNING);
                    // Model a recorded maintenance deletion without weakening production lock writes.
                    for (var cell : List.of(pos, pos.above())) {
                        MatchPortalStateController.administrativeChange(level, cell);
                        level.getChunkAt(cell).setBlockState(cell, Blocks.AIR.defaultBlockState(), 2);
                    }
                    var nightRooms = topology.nightRooms();
                    controller.synchronize(MatchPhase.NIGHT_SELECTION);
                    controller.reconcilePhysicalStates();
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

    @GameTest public void wedgePreservesBothHalvesExceptDuringNightClosure(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        var player = helper.makeMockServerPlayerInLevel();
        try {
            for (var facing : List.of(Direction.EAST, Direction.WEST)) {
                var open = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.OPEN, true);
                var fixture = doorFixture(level, pos, open, "wedged-door", "Wedged door");
                var inside = DoorGeometry.closedPanelFace(open).getOpposite();
                var interior = Vec3.atBottomCenterOf(pos.relative(inside));
                var exterior = Vec3.atBottomCenterOf(pos.relative(inside.getOpposite()));
                var blocked = DoorGeometry.currentPanelFace(open);
                var free = Vec3.atBottomCenterOf(pos.relative(blocked.getOpposite()));
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), blocked.getOpposite(), pos, false);
                var upper = new BlockHitResult(Vec3.atCenterOf(pos.above()), blocked.getOpposite(), pos.above(), false);
                var top = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
                var ownership = new RoomOwnership(Map.of(fixture.houseRoom(), player.getUUID()));
                var controller = new MatchPortalStateController(level, fixture.topology(), ownership);
                try {
                    controller.synchronize(MatchPhase.FREE_DAY);
                    UUID wedge = UUID.randomUUID();
                    player.setPos(Vec3.atBottomCenterOf(pos.relative(blocked)));
                    helper.assertFalse(controller.installWedge(player, hit, wedge), "Exterior placement must fail");
                    player.setPos(free);
                    helper.assertFalse(controller.installWedge(player, upper, wedge), "The upper door half has no mount");
                    helper.assertFalse(controller.installWedge(player, top, wedge), "The top face has no mount");
                    helper.assertTrue(controller.installWedge(player, hit, wedge), "The inside lower panel accepts one wedge");
                    helper.assertFalse(controller.installWedge(player, hit, UUID.randomUUID()), "Second placement must fail");
                    helper.assertFalse(controller.breach(pos.above()), "A crowbar cannot breach the other half");
                    helper.assertFalse(controller.openOnceWithBypass(player, pos, null), "A lockpick cannot bypass the wedge");
                    helper.assertFalse(level.setBlock(pos.above(), fixture.originalUpper().setValue(DoorBlock.OPEN, false), 2),
                        "An external write cannot close the wedged door");

                    controller.synchronize(MatchPhase.NIGHT_SELECTION);
                    controller.reconcilePhysicalStates();
                    helper.assertTrue(controller.isWedged(pos), "The wedge stays installed at night");
                    helper.assertFalse(controller.removeWedge(pos, wedge), "The wedge cannot be removed during night");
                    helper.assertFalse(level.getBlockState(pos).getValue(DoorBlock.OPEN)
                        || level.getBlockState(pos.above()).getValue(DoorBlock.OPEN), "Night closes both halves");
                    controller.synchronize(MatchPhase.FREE_DAY);
                    controller.reconcilePhysicalStates();
                    helper.assertTrue(level.getBlockState(pos) == fixture.originalLower()
                        && level.getBlockState(pos.above()) == fixture.originalUpper(), "Day restores the captured pair");

                    helper.assertFalse(controller.removeWedge(pos, UUID.randomUUID()), "Removal must name the installed wedge");
                    helper.assertTrue(controller.removeWedge(pos, wedge), "The installed wedge can be removed once");
                    helper.assertFalse(controller.removeWedge(pos, wedge), "Repeated removal cannot recover another wedge");
                    helper.assertTrue(controller.breach(pos), "Breach works after removal");
                    helper.assertFalse(controller.installWedge(player, hit, wedge), "A breached door cannot be wedged");

                    controller.synchronize(MatchPhase.NIGHT_SELECTION);
                    controller.reconcilePhysicalStates();
                    controller.synchronize(MatchPhase.FREE_DAY);
                    player.setPos(interior);
                    var closedHit = new BlockHitResult(Vec3.atCenterOf(pos), inside, pos, false);
                    helper.assertTrue(controller.installWedge(player, closedHit, wedge), "The wedge also holds a closed door");
                    var panelCenter = DoorGeometry.panelGeometry(level.getBlockState(pos), true).bounds().move(pos).getCenter();
                    var navigation = new MinecraftNavigationWorld(level, player, (cell, approach) -> true);
                    var crossing = new AABB(panelCenter, panelCenter).inflate(0.05);
                    helper.assertFalse(navigation.collisions(crossing).isEmpty(),
                        "Navigation must use the real closed panel for a landing candidate");
                    helper.assertFalse(navigation.collisions(crossing, interior, exterior).isEmpty(),
                        "Navigation must not plan an opening through a wedged door");
                } finally {
                    controller.release();
                }
            }
            helper.succeed();
        } finally {
            player.discard();
        }
    }

    @GameTest public void incompatibleRuntimeDoorFailsValidationWithoutMutation(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        var fixture = portalGrid(pos, 2, 2);
        var grid = fixture.grid();
        var cells = fixture.cells();
        var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        populateDoorCorridor(grid, cells, pos,
            lower.setValue(net.minecraft.world.level.block.DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER),
            lower.setValue(net.minecraft.world.level.block.DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER));
        var house = new net.methanium.veiled.map.model.position.PositionRegion(pos.getX() - 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0, 1);
        var map = portalMap(pos, house, "runtime-door", "Runtime door");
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
                    // Snapshot compilation keeps surrounding air independent of the live redstone fixture.
                    var fixture = portalGrid(pos, 1, 1);
                    var grid = fixture.grid();
                    var cells = fixture.cells();
                    cells[grid.index(pos)] = published;
                    cells[grid.index(pos.relative(face))] = water ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
                    cells[grid.index(pos.relative(face.getOpposite()))] = water ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
                    var anchor = new net.methanium.veiled.map.model.position.PositionRegion(pos.getX(), pos.getY(), pos.getZ(), 0, 0, 1);
                    var map = new net.methanium.veiled.map.model.MapDefinition(net.methanium.veiled.map.model.MapDefinition.CURRENT_SCHEMA,
                        "portal-states", "Portal states", "test", new net.methanium.veiled.map.model.geometry.CircularPlayArea(pos.getX(), pos.getZ(), 10),
                        anchor, List.of(), List.of(anchor), net.methanium.veiled.config.model.GameConfigs.standard(), 1);
                    var topology = AcousticTopologyCompiler.compile(map, grid, Map.of(), cells);
                    var ownership = new RoomOwnership(Map.of(topology.nightRooms().roomAt(pos.relative(face)), UUID.randomUUID()));
                    var changed = published.cycle(BlockStateProperties.OPEN).cycle(BlockStateProperties.WATERLOGGED);
                    level.setBlock(pos, changed, 2);
                    var controller = new MatchPortalStateController(level, topology, ownership);
                    try {
                        controller.synchronize(MatchPhase.NIGHT_SELECTION);
                        controller.reconcilePhysicalStates();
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
    private record DoorFixture(AcousticTopology topology, AcousticRoomId houseRoom, BlockState originalLower,
            BlockState originalUpper) {}

    private static DoorFixture doorFixture(ServerLevel level, BlockPos pos, BlockState lower, String id, String name) {
        var upper = lower.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
            net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
        var fixture = portalGrid(pos, 2, 2);
        populateDoorCorridor(fixture.grid(), fixture.cells(), pos, lower, upper);
        var inside = pos.west();
        var house = new net.methanium.veiled.map.model.position.PositionRegion(inside.getX(), inside.getY(), inside.getZ(), 0, 0, 1);
        var topology = AcousticTopologyCompiler.compile(portalMap(pos, house, id, name), fixture.grid(), Map.of(), fixture.cells());
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(pos, lower, 2);
        level.setBlock(pos.above(), upper, 2);
        return new DoorFixture(topology, topology.nightRooms().roomAt(inside), level.getBlockState(pos), level.getBlockState(pos.above()));
    }

    private record PortalGrid(AcousticGrid grid, net.minecraft.world.level.block.state.BlockState[] cells) {}

    private static PortalGrid portalGrid(BlockPos pos, int xRadius, int upperY) {
        var grid = new AcousticGrid(pos.getX() - xRadius, pos.getX() + xRadius, pos.getY() - 1, pos.getY() + upperY,
            pos.getZ() - 1, pos.getZ() + 1);
        var cells = new net.minecraft.world.level.block.state.BlockState[grid.cellCount()];
        java.util.Arrays.fill(cells, Blocks.STONE.defaultBlockState());
        return new PortalGrid(grid, cells);
    }

    private static void populateDoorCorridor(AcousticGrid grid, net.minecraft.world.level.block.state.BlockState[] cells,
            BlockPos pos, net.minecraft.world.level.block.state.BlockState lower,
            net.minecraft.world.level.block.state.BlockState upper) {
        for (int y = 0; y <= 1; y++) {
            cells[grid.index(pos.west().above(y))] = Blocks.AIR.defaultBlockState();
            cells[grid.index(pos.east().above(y))] = Blocks.AIR.defaultBlockState();
            cells[grid.index(pos.above(y))] = y == 0 ? lower : upper;
        }
    }

    private static net.methanium.veiled.map.model.MapDefinition portalMap(BlockPos pos,
            net.methanium.veiled.map.model.position.PositionRegion house, String id, String name) {
        return new net.methanium.veiled.map.model.MapDefinition(net.methanium.veiled.map.model.MapDefinition.CURRENT_SCHEMA,
            id, name, "test", new net.methanium.veiled.map.model.geometry.CircularPlayArea(pos.getX(), pos.getZ(), 10),
            house, List.of(new net.methanium.veiled.map.model.position.PlayerSlot(house, house)), List.of(house),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1);
    }
}

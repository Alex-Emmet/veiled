package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.runtime.RuntimeMap;

import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;

import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.position.*;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.methanium.veiled.infrastructure.world.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class NightMovementGameTests {
    @GameTest
    public void hardRoomLockRestoresLastPositionAndUsesAnchorAfterAssignmentChange(GameTestHelper helper) {
        var level = helper.getLevel();
        var source = helper.absolutePos(new BlockPos(1, 2, 1));
        var inside = source.north();
        var boundary = source.east();
        var outside = boundary.east();
        var grid = new AcousticGrid(source.getX(), outside.getX(), source.getY(), source.getY() + 1, inside.getZ(), source.getZ());
        for (int y = 0; y <= 1; y++) {
            grid.set(grid.index(source.above(y)), AcousticCellType.AIR);
            grid.set(grid.index(inside.above(y)), AcousticCellType.AIR);
            grid.set(grid.index(boundary.above(y)), AcousticCellType.ROOM_BORDER);
            grid.set(grid.index(outside.above(y)), AcousticCellType.AIR);
        }
        var builder = new NightRoomIndexBuilder(grid);
        while (!builder.complete()) builder.step(2);
        var topology = new AcousticTopology(grid, builder.finish(), List.of(boundary), List.of());
        var house = new PositionRegion(source.getX() + 0.5, source.getY(), source.getZ() + 0.5, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "movement-test", "Movement test", "test",
            new CircularPlayArea(house.x(), house.z(), 5), house, List.of(new PlayerSlot(house, house)), List.of(house),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1);
        var runtime = new RuntimeMap(map, "movement-test", level, WorldPurpose.MATCH);
        var room = topology.nightRooms().roomAt(source);
        var player = helper.makeMockServerPlayerInLevel();
        var controller = movementController(level, runtime, topology, room, house, player, "MovementProbe");
        try {
            player.setPos(house.x(), house.y(), house.z());
            controller.assign(player.getUUID(), PositionAssignments.hardRoom(PositionKind.HOUSE, house, room));
            player.setPos(inside.getX() + 0.5, inside.getY(), inside.getZ() + 0.5);
            controller.tick(1);
            var remembered = player.position();
            player.setPos(boundary.getX() + 0.5, boundary.getY(), boundary.getZ() + 0.5);
            controller.tick(2);
            helper.assertTrue(player.position().equals(remembered), "Boundary crossing must immediately restore the last valid position");
            helper.assertTrue(controller.transition(player.getUUID()) == null, "Hard locks must not wait for an arrival deadline");
            player.setPos(outside.getX() + 0.5, outside.getY(), outside.getZ() + 0.5);
            controller.tick(3);
            helper.assertTrue(player.position().equals(remembered), "Teleporting into another room must restore the last valid position");
            player.setPos(outside.getX() + 0.5, outside.getY(), outside.getZ() + 0.5);
            controller.assign(player.getUUID(), PositionAssignments.hardRoom(PositionKind.HOUSE, house, room));
            controller.tick(4);
            helper.assertTrue(player.blockPosition().equals(source), "A new assignment must not reuse a stale previous position");
            helper.assertTrue(player.getDeltaMovement().lengthSqr() == 0, "Hard correction must clear crossing velocity");
        } finally {
            controller.clear();
            player.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void sameRoomBoundaryCrossingRestoresPosition(GameTestHelper helper) {
        for (var boundaryType : List.of(AcousticCellType.ROOM_BORDER, AcousticCellType.PORTAL, AcousticCellType.SOLID)) {
            var source = helper.absolutePos(new BlockPos(1, 2, 1));
            var boundary = source.east();
            var outside = boundary.east();
            var grid = new AcousticGrid(source.getX(), outside.getX(), source.getY(), source.getY() + 1,
                source.getZ() - 1, source.getZ());
            for (int index = 0; index < grid.cellCount(); index++) grid.set(index, AcousticCellType.AIR);
            // SOLID only obstructs the upper body, so a feet-only path check would allow crossing.
            for (int y = boundaryType == AcousticCellType.SOLID ? 1 : 0; y <= 1; y++)
                grid.set(grid.index(boundary.above(y)), boundaryType);
            var builder = new NightRoomIndexBuilder(grid);
            while (!builder.complete()) builder.step(2);
            var topology = new AcousticTopology(grid, builder.finish(), List.of(), boundaryType == AcousticCellType.PORTAL
                 ? List.of(new PortalDescriptor(boundary, PortalKind.DOOR, net.minecraft.core.Direction.EAST, AcousticMedium.AIR),
                     new PortalDescriptor(boundary.above(), PortalKind.DOOR, net.minecraft.core.Direction.EAST, AcousticMedium.AIR)) : List.of());
            var room = topology.nightRooms().roomAt(source);
            helper.assertTrue(room.equals(topology.nightRooms().roomAt(outside)), "Alternate air route must join endpoints into one room");
            var house = new PositionRegion(source.getX() + 0.5, source.getY(), source.getZ() + 0.5, 0, 0, 1);
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "leak-test", "Leak test", "test",
                new CircularPlayArea(house.x(), house.z(), 5), house, List.of(new PlayerSlot(house, house)), List.of(house),
                net.methanium.veiled.config.model.GameConfigs.standard(), 1);
            var level = helper.getLevel();
            var player = helper.makeMockServerPlayerInLevel();
            var runtime = new RuntimeMap(map, "leak-test", level, WorldPurpose.MATCH);
            var controller = movementController(level, runtime, topology, room, house, player, "LeakProbe");
            try {
                player.setPos(house.x(), house.y(), house.z());
                controller.assign(player.getUUID(), PositionAssignments.hardRoom(PositionKind.HOUSE, house, room));
                var remembered = player.position();
                player.setPos(boundary.getX() + 0.5, boundary.getY(), boundary.getZ() + 0.5);
                controller.tick(1);
                helper.assertTrue(player.position().equals(remembered), "Feet and upper body must both occupy valid room cells");
                var collision = new PublishedRoomCollision(topology, room);
                var crossing = new net.minecraft.world.phys.Vec3(2, 0, 0);
                var walking = new net.minecraft.world.phys.Vec3(0, 0, -1);
                helper.assertTrue(!collision.accepts(player.getBoundingBox(), crossing),
                    "Full-body movement must detect the published obstruction between same-room endpoints");
                helper.assertTrue(collision.accepts(player.getBoundingBox(), walking),
                    "The alternate passage must remain open to the full body");
                for (boolean open : List.of(true, false)) {
                    if (boundaryType == AcousticCellType.PORTAL) level.setBlockAndUpdate(boundary,
                         Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.OPEN, open));
                    player.setPos(outside.getX() + 0.5, outside.getY(), outside.getZ() + 0.5);
                    controller.tick(1);
                    helper.assertTrue(player.position().equals(remembered), "Crossing " + boundaryType
                        + " within one room must restore position, open=" + open);
                }
                player.setPos(source.getX() + 0.5, source.getY(), source.getZ() - 0.5);
                controller.tick(2);
                helper.assertTrue(player.getZ() == source.getZ() - 0.5, "Movement inside the room without crossing a boundary must be allowed");
            } finally {
                controller.clear();
                player.discard();
            }
        }
        helper.succeed();
    }

    private static PositionController movementController(net.minecraft.server.level.ServerLevel level, RuntimeMap runtime,
            AcousticTopology topology, net.methanium.veiled.spatial.geometry.AcousticRoomId room,
            PositionRegion house, net.minecraft.server.level.ServerPlayer player, String name) {
        var host = new MinecraftMatchHost(level.getServer(), new PreparedMatchRuntime(runtime, new AcousticRuntime(level, topology),
            new RuntimePositionPlan(Map.of(0, room))), new WorldLocation(level, house), Map.of(player.getUUID(), name),
            net.methanium.veiled.server.ServerRuntime.get(level.getServer()).voice());
        return new PositionController(host.movement(), ignored -> {});
    }
}

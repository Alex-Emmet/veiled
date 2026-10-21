package net.methanium.veiled.acoustic;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.methanium.veiled.voice.VeiledVoiceRouting;
import net.minecraft.world.phys.Vec3;

public final class AcousticRuntimeGameTests {
    @GameTest public void trapdoorRotationAndRedstoneChangeDaySoundButNotNightGeometry(GameTestHelper helper) {
        var level = helper.getLevel();
        var source = helper.absolutePos(new BlockPos(1, 2, 1));
        var door = source.east();
        var target = door.east();
        var published = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(BlockStateProperties.OPEN, true)
            .setValue(net.minecraft.world.level.block.TrapDoorBlock.FACING, net.minecraft.core.Direction.WEST);
        level.setBlockAndUpdate(door, published);
        var grid = new AcousticGrid(source.getX(), target.getX(), source.getY(), source.getY(), source.getZ(), source.getZ());
        grid.set(grid.index(source), AcousticCellType.AIR);
        grid.set(grid.index(target), AcousticCellType.AIR);
        grid.set(grid.index(door), AcousticCellType.PORTAL);
        var descriptors = List.of(PortalDescriptor.capture(door, published));
        var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid,
            new PublishedAcousticGeometry(grid, descriptors)), List.of(), descriptors);
        var runtime = new AcousticRuntime(level, topology);
        var speaker = helper.makeMockServerPlayerInLevel();
        var listener = helper.makeMockServerPlayerInLevel();
        speaker.setPos(source.getX() + 0.5, source.getY(), source.getZ() + 0.5);
        listener.setPos(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
        try {
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Upright plate must block eastward audio");
            long revision = runtime.portalRevision();
            level.setBlockAndUpdate(door, published.setValue(BlockStateProperties.OPEN, false));
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Horizontal plate must allow lateral audio");
            helper.assertTrue(runtime.portalRevision() > revision && runtime.cost(speaker.getUUID(), listener.getUUID()) == 2,
                "Rotation must invalidate cached paths without adding an ordinary-door penalty");
            runtime.tick(List.of(speaker, listener), AcousticMode.NIGHT);
            helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Night must use published upright plate");
            var room = topology.nightRooms().roomAt(source);
            helper.assertFalse(runtime.movementStayedInNightRoom(Vec3.atCenterOf(door), Vec3.atCenterOf(target), room),
                "Current horizontal plate must not open published night boundary");
            speaker.setPos(door.getX() + 0.5, door.getY(), door.getZ() + 0.5);
            listener.setPos(source.getX() + 0.5, source.getY(), source.getZ() + 0.5);
            runtime.tick(List.of(speaker, listener), AcousticMode.NIGHT);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Trapdoor volume must support night speech in its room");
            level.setBlockAndUpdate(door.north(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            helper.assertTrue(level.getBlockState(door).getValue(BlockStateProperties.OPEN)
                && level.getBlockState(door).getValue(BlockStateProperties.POWERED), "Redstone must still open the trapdoor");
            helper.assertTrue(runtime.topology().nightRooms() == topology.nightRooms(), "Night rooms must remain immutable");
        } finally {
            VeiledVoiceRouting.clear(); speaker.discard(); listener.discard();
        }
        helper.succeed();
    }

    @GameTest public void solidPaneAndWallSamplesKeepOnePhysicallyIntersectedVoiceRoom(GameTestHelper helper) {
        var level = helper.getLevel();
        var air = helper.absolutePos(new BlockPos(1, 2, 1));
        var solid = air.east();
        var speaker = helper.makeMockServerPlayerInLevel();
        var listener = helper.makeMockServerPlayerInLevel();
        try {
            for (var block : List.of(Blocks.GLASS_PANE, Blocks.COBBLESTONE_WALL)) {
                var grid = new AcousticGrid(air.getX(), solid.getX(), air.getY(), air.getY() + 1, air.getZ(), air.getZ());
                var type = new AcousticClassifier().classify(block.defaultBlockState());
                helper.assertTrue(type == AcousticCellType.SOLID, "Pane and wall must remain acoustic solids");
                for (int y = 0; y <= 1; y++) {
                    grid.set(grid.index(air.above(y)), AcousticCellType.AIR);
                    grid.set(grid.index(solid.above(y)), type);
                    level.setBlockAndUpdate(solid.above(y), block.defaultBlockState());
                }
                var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid), List.of(), List.of());
                var runtime = new AcousticRuntime(level, topology);
                speaker.setPos(solid.getX() + 0.05, solid.getY(), solid.getZ() + 0.5);
                listener.setPos(air.getX() + 0.5, air.getY(), air.getZ() + 0.5);
                for (var mode : AcousticMode.values()) {
                    runtime.tick(List.of(speaker, listener), mode);
                    helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Intersected air room must retain speech in " + mode);
                    helper.assertTrue(runtime.voiceSnapshot().canHear(listener.getUUID(), speaker.getUUID()), "Listener must use that same single room");
                }
            }
        } finally {
            VeiledVoiceRouting.clear(); speaker.discard(); listener.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void doorPollingRepublishesHearabilityWithoutRebuildingRooms(GameTestHelper helper) {
        var level = helper.getLevel();
        var source = helper.absolutePos(new BlockPos(1, 2, 1));
        var door = source.east();
        var target = door.east();
        level.setBlockAndUpdate(door.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(door, Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.OPEN, true)
            .setValue(net.minecraft.world.level.block.DoorBlock.FACING, net.minecraft.core.Direction.EAST));
        var grid = new AcousticGrid(source.getX(), target.getX(), source.getY(), source.getY(), source.getZ(), source.getZ());
        grid.set(grid.index(source), AcousticCellType.AIR);
        grid.set(grid.index(door), AcousticCellType.PORTAL);
        grid.set(grid.index(target), AcousticCellType.AIR);
        var descriptors = List.of(PortalDescriptor.capture(door, level.getBlockState(door)));
        var builder = new NightRoomIndexBuilder(grid, new PublishedAcousticGeometry(grid, descriptors));
        while (!builder.complete()) builder.step(2);
        var topology = new AcousticTopology(grid, builder.finish(), List.of(), descriptors);
        var runtime = new AcousticRuntime(level, topology);
        var speaker = helper.makeMockServerPlayerInLevel();
        var listener = helper.makeMockServerPlayerInLevel();
        speaker.setPos(source.getX() + 0.5, source.getY(), source.getZ() + 0.5);
        listener.setPos(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
        try {
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Open portal must transmit voice");
            helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), speaker.getUUID()), "Speakers must not hear themselves");
            helper.assertFalse(runtime.voiceSnapshot().canHear(listener.getUUID(), listener.getUUID()), "Listeners must not hear themselves");
            helper.assertTrue(runtime.trace(speaker.getUUID(), listener.getUUID()).cost() == runtime.cost(speaker.getUUID(), listener.getUUID()),
                "Trace must match the cached distance field");
            var initial = runtime.voiceSnapshot();
            var rooms = topology.nightRooms();
            long revision = runtime.portalRevision();
            runtime.tick(List.of(speaker, listener), AcousticMode.NIGHT);
            helper.assertFalse(VeiledVoiceRouting.snapshot().canHear(speaker.getUUID(), listener.getUUID()), "Night must replace daytime voice routes");
            helper.assertFalse(runtime.trace(speaker.getUUID(), listener.getUUID()).reachable(), "Night trace must be blocked");
            helper.assertTrue(runtime.cost(speaker.getUUID(), listener.getUUID()) == AcousticConstants.IMPASSABLE, "Night cost must be blocked");
            helper.assertTrue(runtime.portalRevision() == revision, "Night closure must not change physical portals");
            listener.setPos(source.getX() + 0.5, source.getY(), source.getZ() + 0.5);
            runtime.tick(List.of(speaker, listener), AcousticMode.NIGHT);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Same registered room must retain night speech");
            speaker.setPos(door.getX() + 0.5, door.getY(), door.getZ() + 0.5);
            runtime.tick(List.of(speaker, listener), AcousticMode.NIGHT);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Doorway voxel must retain house speech");
            helper.assertTrue(runtime.cost(speaker.getUUID(), listener.getUUID()) != AcousticConstants.IMPASSABLE, "Doorway diagnostics must agree with speech");
            speaker.setPos(source.getX() + 0.5, source.getY(), source.getZ() + 0.5);
            listener.setPos(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Day must restore open portal routes");
            level.setBlockAndUpdate(door, level.getBlockState(door).setValue(BlockStateProperties.OPEN, false));
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertTrue(runtime.portalRevision() > revision, "Closed portal must invalidate source fields");
            helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Closed portal must block voice");
            helper.assertFalse(runtime.trace(speaker.getUUID(), listener.getUUID()).reachable(), "Closed portal must block the trace");
            helper.assertTrue(initial.canHear(speaker.getUUID(), listener.getUUID()), "Published snapshots must remain immutable");
            level.setBlockAndUpdate(door, level.getBlockState(door).setValue(BlockStateProperties.OPEN, true));
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Reopened portal must restore voice");
            helper.assertTrue(runtime.topology() == topology && topology.nightRooms() == rooms, "Portal changes must not rebuild topology");
            helper.assertTrue(!runtime.locateNightRoom(speaker).equals(runtime.locateNightRoom(listener)), "Open portal must not merge night rooms");
        } finally {
            VeiledVoiceRouting.clear();
            speaker.discard();
            listener.discard();
        }
        helper.succeed();
    }
}

package net.methanium.veiled.acoustic;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.methanium.veiled.voice.VeiledVoiceRouting;

public final class AcousticRuntimeGameTests {
    @GameTest
    public void doorPollingRepublishesHearabilityWithoutRebuildingRooms(GameTestHelper helper) {
        var level = helper.getLevel();
        var source = helper.absolutePos(new BlockPos(1, 2, 1));
        var door = source.east();
        var target = door.east();
        level.setBlockAndUpdate(door, Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(BlockStateProperties.OPEN, true));
        var grid = new AcousticGrid(source.getX(), target.getX(), source.getY(), source.getY(), source.getZ(), source.getZ());
        grid.set(grid.index(source), AcousticCellType.AIR);
        grid.set(grid.index(door), AcousticCellType.PORTAL);
        grid.set(grid.index(target), AcousticCellType.AIR);
        var builder = new NightRoomIndexBuilder(grid);
        while (!builder.complete()) builder.step(2);
        var topology = new AcousticTopology(grid, builder.finish(), List.of(), List.of(new PortalDescriptor(door, PortalKind.TRAPDOOR)));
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
            helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Boundary fallback must not authorize night speech");
            helper.assertTrue(runtime.cost(speaker.getUUID(), listener.getUUID()) == AcousticConstants.IMPASSABLE, "Boundary fallback must also block diagnostics");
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

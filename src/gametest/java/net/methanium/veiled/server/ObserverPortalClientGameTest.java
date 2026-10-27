package net.methanium.veiled.server;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.ClientAudienceState;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

/** Exercises client movement prediction against the same server-authorized closed portal. */
@SuppressWarnings("UnstableApiUsage")
public final class ObserverPortalClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var match = new ObserverTestMatch[1];
        var door = new BlockPos(1, -60, 0);
        var spawn = new PositionRegion(.5, -60, .5, 0, 0, 1);
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            context.waitFor(client -> client.player != null && client.gui.screen() == null);
            context.waitTicks(5);
            var id = context.computeOnClient(client -> client.player.getUUID());
            try {
                world.runOnServer(server -> {
                    var manager = ServerRuntime.get(server);
                    // Install after compilation so this test does not need an acoustic wall frame.
                    match[0] = new ObserverTestMatch(manager, server.overworld(), spawn, List.of(UUID.randomUUID()));
                    var state = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
                    server.overworld().setBlock(door, state, 2);
                    server.overworld().setBlock(door.above(), state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
                    manager.observe(server.getPlayerList().getPlayer(id), ObserverMode.NORMAL);
                });
                context.waitFor(client -> ClientAudienceState.inObservedMatch() && client.level.getBlockState(door).is(Blocks.OAK_DOOR));
                context.runOnClient(client -> {
                    var player = client.player;
                    player.setPos(.5, -60, .5);
                    player.input.keyPresses = net.minecraft.world.entity.player.Input.EMPTY;
                    player.move(MoverType.SELF, new Vec3(1, 0, 0));
                    if (player.getX() > .9) throw new AssertionError("Walking observer crossed a closed door");
                    player.setPos(.5, -60, .5);
                    player.input.keyPresses = new net.minecraft.world.entity.player.Input(false, false, false, false, false, true, false);
                    player.move(MoverType.SELF, new Vec3(.6, 0, 0));
                    if (player.getX() < 1) throw new AssertionError("Client prediction blocked sneaking portal traversal");
                    player.input.keyPresses = net.minecraft.world.entity.player.Input.EMPTY;
                    player.move(MoverType.SELF, new Vec3(.7, 0, 0));
                    if (player.getX() < 1.7) throw new AssertionError("Uncrouching inside a doorway blocked exit");
                });
                world.runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(id);
                    player.setPos(.5, -60, .5);
                    player.setShiftKeyDown(true);
                    player.move(MoverType.SELF, new Vec3(.6, 0, 0));
                    player.setShiftKeyDown(false);
                    player.move(MoverType.SELF, new Vec3(.7, 0, 0));
                    if (player.getX() < 1.7) throw new AssertionError("Server collision disagrees with client traversal");
                    if (server.overworld().getBlockState(door).getValue(DoorBlock.OPEN)) throw new AssertionError("Traversal changed the door state");
                });
            } finally {
                world.runOnServer(server -> { if (match[0] != null) match[0].close(); });
            }
        }
    }
}

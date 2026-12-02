package net.methanium.veiled.server.runtime;

import net.methanium.veiled.client.session.*;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.audience.ObserverMode;
import net.methanium.veiled.server.ObserverTestMatch;
import net.methanium.veiled.server.ServerRuntime;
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
                    manager.observerLifecycle().observe(server.getPlayerList().getPlayer(id), ObserverMode.NORMAL);
                });
                context.waitFor(client -> ClientAudienceState.inObservedMatch() && client.level.getBlockState(door).is(Blocks.OAK_DOOR));
                context.runOnClient(client -> {
                    var player = client.player;
                    var tag = client.level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.BLOCK)
                        .get(net.methanium.veiled.world.spatial.ObserverPortalCollisionPolicy.EXTRA_PASSABLE)
                        .orElseThrow(() -> new AssertionError("Observer passage tag was not synchronized"));
                    if (tag.size() != 0) throw new AssertionError("Default observer passage tag must be empty");
                    var before = client.level.getBlockState(door);
                    var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(door), Direction.UP, door, false);
                    var result = net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker().interact(
                        player, client.level, net.minecraft.world.InteractionHand.MAIN_HAND, hit);
                    if (result != net.minecraft.world.InteractionResult.FAIL) throw new AssertionError("Observer door use was not cancelled");
                    assertPassageFeedback();
                    if (!client.level.getBlockState(door).equals(before)) throw new AssertionError("Passage hint changed the door");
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
                    var tag = server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.BLOCK)
                        .get(net.methanium.veiled.world.spatial.ObserverPortalCollisionPolicy.EXTRA_PASSABLE)
                        .orElseThrow(() -> new AssertionError("Observer passage tag is missing on server"));
                    if (tag.size() != 0) throw new AssertionError("Default observer passage tag must be empty");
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
    private static void assertPassageFeedback() {
        try {
            var field = net.methanium.veiled.client.hud.ClientUiState.class.getDeclaredField("interactionFeedback");
            field.setAccessible(true);
            var feedback = field.get(null);
            if (feedback == null) throw new AssertionError("No passage feedback was shown");
            var text = feedback.getClass().getDeclaredMethod("text");
            var remaining = feedback.getClass().getDeclaredMethod("remainingVisibleTicks");
            text.setAccessible(true); remaining.setAccessible(true);
            var component = (net.minecraft.network.chat.Component) text.invoke(feedback);
            if (!(component.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents translation)
                    || !translation.getKey().equals("message.veiled.observe.sneak_through")
                    || !remaining.invoke(feedback).equals(net.methanium.veiled.config.model.VeiledTicks.seconds(3)))
                throw new AssertionError("Incorrect passage hint or duration");
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

}

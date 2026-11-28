package net.methanium.veiled.server.item;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.payload.inventory.TuneWavewatcherPayload;
import net.methanium.veiled.network.receiver.inventory.PlacedItemNetworking;
import net.methanium.veiled.server.ObserverTestMatch;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.item.audio.RadioFrequency;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Hud;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class WavewatcherClientGameTest implements FabricClientGameTest {
    private record Station(ObserverTestMatch match, ServerPlayer planter, BlockPos publicBug, BlockPos privateBug,
            int publicFrequency, int privateFrequency) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().createServer(TestServerProperties.ephemeralPort());
                var connection = world.connect()) {
            context.waitFor(client -> client.player != null && client.level != null && client.gui.screen() == null);
            var listenerId = context.computeOnClient(client -> client.player.getUUID());
            var station = new Station[1];
            try {
                world.runOnServer(server -> station[0] = setup(server, listenerId));
                context.waitFor(client -> VeiledItems.kind(client.player.getMainHandItem().getItem()) == ItemKind.WAVEWATCHER);
                context.runOnClient(client -> client.mouseHandler.grabMouse());
                var fixture = station[0];
                int initial = RadioFrequency.MINIMUM;
                context.getInput().lookAt(180, 0);
                context.waitFor(client -> frequency(client, initial));
                context.getInput().pressKey(options -> options.keyUse);
                context.waitTicks(8);
                if (!context.computeOnClient(client -> frequency(client, initial)))
                    throw new AssertionError("Right-click changed the tuning");
                context.runOnClient(client -> {
                    var stack = client.player.getMainHandItem();
                    ClientPlayNetworking.send(new TuneWavewatcherPayload(
                        UUID.fromString(stack.get(VeiledItems.ITEM_INSTANCE)), stack.get(VeiledItems.ITEM_REVISION) + 1, 1));
                });
                context.waitTicks(8);
                if (!context.computeOnClient(client -> frequency(client, initial)))
                    throw new AssertionError("A stale item revision changed the tuning");

                Veiled.LOGGER.info("Wavewatcher frequency capture started");
                context.getInput().lookAt(fixture.publicBug());
                context.waitTicks(24);
                context.getInput().holdKey(options -> options.keyShift);
                try {
                    tuneUpTo(context, initial, fixture.publicFrequency());
                    context.takeScreenshot("wavewatcher-shift-scroll");
                    context.waitTicks(18);
                    context.getInput().scroll(-1);
                    context.waitFor(client -> frequency(client, RadioFrequency.step(fixture.publicFrequency(), -1)));
                    context.waitTicks(18);
                } finally {
                    context.getInput().releaseKey(options -> options.keyShift);
                }

                context.getInput().lookAt(fixture.privateBug());
                context.getInput().holdKey(options -> options.keyShift);
                try {
                    tuneUpTo(context, RadioFrequency.step(fixture.publicFrequency(), -1), fixture.privateFrequency());
                } finally {
                    context.getInput().releaseKey(options -> options.keyShift);
                }
                context.waitTicks(15);
                if (!context.computeOnClient(client -> frequency(client, fixture.privateFrequency())))
                    throw new AssertionError("The display changed while aiming at the private bug");

                context.getInput().scroll(-1);
                context.waitFor(client -> VeiledItems.kind(client.player.getMainHandItem().getItem()) != ItemKind.WAVEWATCHER
                    && actionBar(client).getString().isEmpty());
                context.waitTicks(24);
                Veiled.LOGGER.info("Wavewatcher frequency capture finished");
            } finally {
                world.runOnServer(server -> {
                    var installed = station[0];
                    if (installed == null) return;
                    ServerRuntime.get(server).audioDevices().close();
                    installed.match().close();
                    server.getPlayerList().remove(installed.planter());
                });
            }
        }
    }

    private static Station setup(MinecraftServer server, UUID listenerId) {
        var manager = ServerRuntime.get(server);
        var player = server.getPlayerList().getPlayer(listenerId);
        var level = player.level();
        var origin = player.blockPosition();
        var publicBug = origin.east(6);
        var privateBug = origin.south(6);
        level.setBlockAndUpdate(publicBug.below(), Blocks.EMERALD_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(privateBug.below(), Blocks.AMETHYST_BLOCK.defaultBlockState());
        for (var bug : List.of(publicBug, privateBug)) {
            for (int height = 0; height < 3; height++)
                level.setBlockAndUpdate(bug.above(height), Blocks.AIR.defaultBlockState());
        }

        var planter = ObserverTestMatch.player(manager, "RadioOperator");
        var match = new ObserverTestMatch(manager, level,
            new PositionRegion(origin.getX() + .5, origin.getY(), origin.getZ() + .5, 180, 0, 1),
            List.of(listenerId, planter.getUUID()));
        try {
            player.setGameMode(GameType.ADVENTURE);
            planter.setGameMode(GameType.ADVENTURE);
            player.connection.teleport(origin.getX() + .5, origin.getY(), origin.getZ() + .5, 180, 0);
            var expected = new GameRandom(RandomDomain.DEVICE_FREQUENCY.seed(1));
            int publicFrequency = expected.betweenInclusive(RadioFrequency.MINIMUM, RadioFrequency.MAXIMUM);
            int privateFrequency = expected.betweenInclusive(RadioFrequency.MINIMUM, RadioFrequency.MAXIMUM);
            plant(match, planter, publicBug, ItemKind.PUBLIC_BUG);
            plant(match, planter, privateBug, ItemKind.PRIVATE_BUG);
            planter.setPos(origin.getX() - 2.5, origin.getY(), origin.getZ() - 2.5);
            planter.setInvisible(true);
            give(match, player, ItemKind.WAVEWATCHER);
            match.session().views().resynchronize(listenerId);
            return new Station(match, planter, publicBug, privateBug, publicFrequency, privateFrequency);
        } catch (Throwable failure) {
            manager.audioDevices().close();
            match.close();
            server.getPlayerList().remove(planter);
            throw failure;
        }
    }

    private static void plant(ObserverTestMatch match, ServerPlayer planter, BlockPos position, ItemKind kind) {
        give(match, planter, kind);
        planter.setPos(position.getX() + .5, position.getY() + 2, position.getZ() + .5);
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(position), Direction.UP, position.below(), false);
        if (PlacedItemNetworking.useOnBlock(planter, planter.level(), InteractionHand.MAIN_HAND, hit) != InteractionResult.SUCCESS)
            throw new AssertionError("Failed to place " + kind);
    }

    private static void give(ObserverTestMatch match, ServerPlayer player, ItemKind kind) {
        player.getInventory().setSelectedSlot(0);
        player.getInventory().setItem(0, ItemStack.EMPTY);
        var session = match.session();
        session.items().create(kind, new ItemLocation.Held(player.getUUID(), 0), 0, session.currentTick());
        session.host().reconcileMatchInventory(session, player.getUUID());
    }

    private static void tuneUpTo(ClientGameTestContext context, int from, int to) {
        int frequency = from;
        while (frequency != to) {
            int next = RadioFrequency.step(frequency, 1);
            context.getInput().scroll(1);
            context.waitFor(client -> frequency(client, next)
                && VeiledItems.kind(client.player.getMainHandItem().getItem()) == ItemKind.WAVEWATCHER);
            context.waitTicks(8);
            frequency = next;
        }
    }

    private static boolean frequency(Minecraft client, int frequency) {
        if (!(actionBar(client).getContents() instanceof TranslatableContents text)
                || !text.getKey().equals("message.veiled.device.frequency")) return false;
        var args = text.getArgs();
        return args.length == 1 && RadioFrequency.display(frequency).equals(args[0]);
    }

    private static Component actionBar(Minecraft client) {
        try {
            var message = Hud.class.getDeclaredField("overlayMessageString");
            message.setAccessible(true);
            var current = (Component) message.get(client.gui.hud);
            return current == null ? Component.empty() : current;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Could not read the action bar", failure);
        }
    }
}

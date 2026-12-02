package net.methanium.veiled.client.network;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.client.session.ClientHandState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.network.compatibility.ReleaseCompatibility;
import net.methanium.veiled.network.compatibility.ReleaseProtocolPayload;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

@SuppressWarnings("UnstableApiUsage")
public final class GameplayReceiptClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null && ClientRoomState.view() != null);
            context.runOnClient(client -> {
                VeiledClientActions.toggleHand(HandState.UP);
                VeiledClientActions.toggleHand(HandState.POINTING);
            });
            context.waitFor(client -> ClientHandState.get(client.player.getUUID()) == HandState.POINTING);
            context.runOnClient(client -> VeiledClientActions.toggleHand(HandState.POINTING));
            context.waitFor(client -> ClientHandState.get(client.player.getUUID()) == HandState.DOWN);
        }

        rejectClientWithoutCurrentRelease(context);
    }

    private static void rejectClientWithoutCurrentRelease(ClientGameTestContext context) {
        var parent = context.computeOnClient(client -> client.gui.screen());
        try (var world = context.worldBuilder().createServer(TestServerProperties.ephemeralPort())) {
            String address = world.computeOnServer(server -> "localhost:" + server.getPort());
            var type = ReleaseProtocolPayload.TYPE;
            @SuppressWarnings("unchecked")
            var receiver = (ClientConfigurationNetworking.ConfigurationPayloadHandler<ReleaseProtocolPayload>)
                context.computeOnClient(client -> ClientConfigurationNetworking.unregisterGlobalReceiver(type));
            if (receiver == null) throw new AssertionError("Current release receiver is missing before the test");

            try {
                context.runOnClient(client -> ConnectScreen.startConnecting(parent, client, ServerAddress.parseString(address),
                    new ServerData("Veiled release GameTest", address, ServerData.Type.OTHER), false, null));
                context.waitFor(client -> client.gui.screen() instanceof DisconnectedScreen || client.player != null);
                context.runOnClient(client -> {
                    String expected = ReleaseCompatibility.reason().getString();
                    if (client.player != null || !(client.gui.screen() instanceof DisconnectedScreen screen)
                            || !screen.getNarrationMessage().getString().contains(expected)) {
                        throw new AssertionError("Client without the current release did not receive the release disconnect");
                    }
                });
            } finally {
                context.runOnClient(client -> {
                    ClientConfigurationNetworking.registerGlobalReceiver(type, receiver);
                    client.gui.setScreen(parent);
                });
            }
        }
    }
}

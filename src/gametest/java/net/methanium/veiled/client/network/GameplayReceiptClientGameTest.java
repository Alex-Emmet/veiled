package net.methanium.veiled.client.network;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.client.session.ClientHandState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.game.mechanics.meeting.HandState;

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
    }
}

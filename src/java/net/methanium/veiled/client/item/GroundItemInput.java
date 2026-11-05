package net.methanium.veiled.client.item;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.CameraViewfinderState;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.network.payload.inventory.InteractGroundItemPayload;
import net.minecraft.client.Minecraft;

public final class GroundItemInput {
    private GroundItemInput() {}

    public static boolean consumeDropPress(Minecraft client) {
        if (client.player == null || !ClientGameState.inGame()) return false;
        if (CameraViewfinderState.isAiming()) return true;
        var target = GroundItemTargeting.findNow(client);
        if (target == null) return false;
        var view = ClientGameState.view();
        ClientPlayNetworking.send(new InteractGroundItemPayload(view.matchId(), target.entityId(),
            target.entityUuid(), target.itemId(), target.revision()));
        return true;
    }
}

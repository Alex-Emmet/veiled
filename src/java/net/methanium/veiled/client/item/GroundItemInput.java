package net.methanium.veiled.client.item;

import net.methanium.veiled.client.session.*;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.network.payload.inventory.InteractGroundItemPayload;

public final class GroundItemInput {
    private GroundItemInput() {}

    public static void requestPickup(GroundItemTargeting.GroundItemTarget target) {
        var view = ClientGameState.view();
        if (view == null || target == null) return;
        ClientPlayNetworking.send(new InteractGroundItemPayload(view.matchId(), target.entityId(),
            target.entityUuid(), target.itemId(), target.revision()));
    }
}

package net.methanium.veiled.client.item;

import net.methanium.veiled.client.session.*;

import java.util.UUID;
import net.methanium.veiled.client.network.ClientGameplayOutbox;
import net.methanium.veiled.client.network.ClientItemRequestIds;
import net.methanium.veiled.client.network.ClientParticipantRequests;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Context;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.network.payload.inventory.InteractGroundItemPayload;

public final class GroundItemInput {
    private GroundItemInput() {}

    public static void requestPickup(GroundItemTargeting.GroundItemTarget target) {
        var view = ClientGameState.view();
        UUID nonce = ClientGameplayOutbox.nonce();
        if (view == null || target == null || nonce == null) return;
        UUID operation = ClientItemRequestIds.create();
        ClientParticipantRequests.send(Family.GROUND_INTERACTION, new Context.Match(view.matchId()), operation,
            new InteractGroundItemPayload(nonce, operation, view.matchId(), target.entityId(), target.entityUuid(),
                target.itemId(), target.revision()), result -> {}, () -> {});
    }
}

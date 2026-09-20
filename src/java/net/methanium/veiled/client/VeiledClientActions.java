package net.methanium.veiled.client;

import java.util.UUID;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.network.AbilityTargetJson;
import net.methanium.veiled.network.payload.SelectAbilityPayload;

public final class VeiledClientActions {
    private VeiledClientActions() {}

    public static void selectAbility(UUID abilityInstance, AbilityTarget target) {
        ClientPlayNetworking.send(new SelectAbilityPayload(abilityInstance, AbilityTargetJson.encode(target)));
    }
}

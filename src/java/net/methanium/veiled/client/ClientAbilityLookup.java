package net.methanium.veiled.client;

import java.util.Optional;
import java.util.UUID;

import net.methanium.veiled.network.view.AbilityView;

public final class ClientAbilityLookup {
    private ClientAbilityLookup() {}

    public static Optional<AbilityView> find(UUID instanceId) {
        var view = ClientGameState.view();
        if (view == null) {
            return Optional.empty();
        }

        return view.abilities().stream()
            .filter(ability -> ability.instanceId().equals(instanceId))
            .findFirst();
    }
}

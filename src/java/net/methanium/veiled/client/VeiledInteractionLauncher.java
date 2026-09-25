package net.methanium.veiled.client;

import java.util.UUID;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.hotbar.HotbarAction;
import net.methanium.veiled.client.screen.VeiledScreen;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.network.payload.ToggleHandPayload;
import net.minecraft.client.Minecraft;

public final class VeiledInteractionLauncher {
    private VeiledInteractionLauncher() {}

    public static void activate(HotbarAction action) {
        if (action instanceof HotbarAction.ToggleHand) {
            if (ClientGameState.view() != null) ClientPlayNetworking.send(new ToggleHandPayload(ClientGameState.view().matchId()));
            return;
        }
        UUID instanceId = ((HotbarAction.Ability) action).instanceId();
        var view = ClientGameState.view();
        if (view == null) return;
        var ability = view.abilities().stream().filter(candidate -> candidate.instanceId().equals(instanceId))
            .findFirst().orElse(null);
        if (ability == null || !ability.availableNow()) return;
        if (ability.targetSpec().kind() == TargetInputKind.NONE) {
            VeiledClientActions.selectAbility(instanceId, new AbilityTarget.NoTarget());
            return;
        }
        var minecraft = Minecraft.getInstance();
        if (minecraft.player != null) minecraft.gui.setScreen(new VeiledScreen(minecraft.player, instanceId));
    }
}

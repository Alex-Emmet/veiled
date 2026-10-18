package net.methanium.veiled.client.screen;

import net.methanium.veiled.client.ClientText;
import net.methanium.veiled.network.view.FinalPlayerView;
import net.minecraft.network.chat.Component;

final class GameResultText {
    private GameResultText() {}

    static Component roleAndStatus(FinalPlayerView player) {
        Component role = player.startingRoleId().equals(player.finalRoleId())
            ? ClientText.role(player.finalRoleId())
            : Component.translatable("screen.veiled.result.transformed",
                ClientText.role(player.startingRoleId()), ClientText.role(player.finalRoleId()));
        return role.copy().append(" · ")
            .append(Component.translatable(player.alive() ? "status.veiled.alive" : "status.veiled.dead"));
    }
}

package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientText;
import net.methanium.veiled.network.view.GameResultView;

public final class GameResultScreen extends Screen {
    public GameResultScreen() {
        super(Component.translatable("screen.veiled.result.title"));
    }

    @Override
    protected void init() {
        GameResultView result = ClientGameState.lastResult();
        if (result == null) return;
        int y = 30;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.result.winner",
            ClientText.team(result.winningTeam())), ignored -> {}).bounds(width / 2 - 150, y, 300, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.result.reason",
            Component.translatable(result.descriptionTranslationKey())), ignored -> {}).bounds(width / 2 - 150, y, 300, 20).build());
        y += 30;
        for (var player : result.players()) {
            Component role = player.startingRoleId().equals(player.finalRoleId())
                ? ClientText.role(player.finalRoleId())
                : Component.translatable("screen.veiled.result.transformed",
                    ClientText.role(player.startingRoleId()), ClientText.role(player.finalRoleId()));
            addRenderableWidget(Button.builder(Component.literal(player.name() + "  ")
                .append(role).append("  ")
                .append(Component.translatable(player.alive() ? "screen.veiled.result.alive" : "screen.veiled.result.dead")),
                ignored -> {}).bounds(width / 2 - 150, y, 300, 20).build());
            y += 24;
        }
    }
}

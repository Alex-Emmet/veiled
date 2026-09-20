package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.Button;

public final class GameInfoScreen
        extends Screen {

    private final Screen back;

    public GameInfoScreen(
        Screen back
    ) {
        super(
            Component.translatable(
                "screen.veiled.game"
            )
        );

        this.back = back;
    }

    @Override
    protected void init() {
        var view = net.methanium.veiled.client.ClientGameState.view();
        String label = view == null ? "No game" : view.phase().name();
        addRenderableWidget(Button.builder(Component.literal(label), button -> {})
            .bounds(width / 2 - 100, 40, 200, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, 70, 200, 20).build());
    }
}

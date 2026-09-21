package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.Button;

public final class KnowledgeScreen
        extends Screen implements LiveVeiledScreen {

    private final Screen back;

    public KnowledgeScreen(
        Screen back
    ) {
        super(
            Component.translatable(
                "screen.veiled.knowledge"
            )
        );

        this.back = back;
    }

    @Override
    protected void init() {
        var view = net.methanium.veiled.client.ClientGameState.view();
        int y = 40;
        if (view != null) {
            for (var entry : view.knowledge()) {
                addRenderableWidget(Button.builder(Component.literal(entry.type() + ": " + entry.value()), button -> {})
                    .bounds(width / 2 - 100, y, 200, 20).build());
                y += 25;
            }
        }
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }
}

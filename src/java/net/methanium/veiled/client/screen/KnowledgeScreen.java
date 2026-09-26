package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.Button;
import net.methanium.veiled.client.screen.KnowledgeTextFormatter;

public final class KnowledgeScreen
        extends VeiledSubScreen {

    public KnowledgeScreen(
        Screen back
    ) {
        super(
            back,
            Component.translatable(
                "screen.veiled.knowledge"
            )
        );
    }

    @Override
    protected void init() {
        var view = net.methanium.veiled.client.ClientGameState.view();
        int y = 40;
        if (view != null) {
            for (var entry : view.knowledge()) {
                if (entry.value().type() == net.methanium.veiled.game.information.InformationValueType.GRIMOIRE) {
                    addRenderableWidget(Button.builder(Component.translatable("knowledge.veiled.grimoire.open"), button ->
                        minecraft.gui.setScreen(new GrimoireScreen(this, entry.value().grimoire())))
                        .bounds(width / 2 - 100, y, 200, 20).build());
                    y += 25;
                    continue;
                }
                addRenderableWidget(Button.builder(KnowledgeTextFormatter.formatTimed(view, entry), button -> {})
                    .bounds(width / 2 - 150, y, 300, 20).build());
                y += 25;
            }
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> goBack())
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }
}

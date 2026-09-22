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
                if (entry.value().type() == net.methanium.veiled.game.information.InformationValueType.GRIMOIRE) {
                    addRenderableWidget(Button.builder(Component.translatable("knowledge.veiled.grimoire.open"), button ->
                        minecraft.gui.setScreen(new GrimoireScreen(this, entry.value().grimoire())))
                        .bounds(width / 2 - 100, y, 200, 20).build());
                    y += 25;
                    continue;
                }
                Component value = KnowledgeTextFormatter.format(view, entry);
                addRenderableWidget(Button.builder(Component.translatable("knowledge.veiled.entry",
                    Component.translatable("knowledge.veiled.type." + entry.type().name().toLowerCase(java.util.Locale.ROOT)), value), button -> {})
                    .bounds(width / 2 - 100, y, 200, 20).build());
                y += 25;
            }
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }
}

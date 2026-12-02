package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterModel;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.screen.widgets.VerticalScrollState;

import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class ClosedLetterSelectorScreen extends LetterSubScreen {
    private final BookAndLettersPanel panel;
    private final Consumer<String> select;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private List<LetterModel> models;

    ClosedLetterSelectorScreen(net.minecraft.client.gui.screens.Screen parent, BookAndLettersPanel panel, List<LetterModel> models, Consumer<String> select) {
        super(parent, Component.translatable("ui.veiled.letters"));
        this.panel = panel;
        RoomNavigation.child(parent, this);
        this.models = List.copyOf(models);
        this.select = select;
    }

    private int viewportHeight() { return Math.max(0, height - 64); }

    @Override
    protected void init() {
        scroll.clamp(models.size() * 24, viewportHeight());
        int buttonWidth = Math.max(1, Math.min(240, width - 8));
        for (int index = 0; index < models.size(); index++) {
            var model = models.get(index);
            int y = 28 + index * 24 - scroll.offset();
            if (y < 28 || y + 20 > height - 36) continue;
            addRenderableWidget(Button.builder(model.title(), ignored -> {
                    goBack();
                    select.accept(model.id());
                }).bounds((width - buttonWidth) / 2, y, buttonWidth, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds((width - buttonWidth) / 2, Math.max(0, height - 24), buttonWidth, Math.min(20, height)).build());
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!scroll.scroll(vertical, models.size() * 24, viewportHeight())) return super.mouseScrolled(x, y, horizontal, vertical);
        rebuildWidgets();
        return true;
    }

    @Override
    public void refreshFromView() {
        panel.refreshFromView();
        models = panel.closedModels();
        rebuildWidgets();
    }
}

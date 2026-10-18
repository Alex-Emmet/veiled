package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class ClosedLetterSelectorScreen extends VeiledSubScreen {
    private final BookAndLetterScreen parent;
    private final Consumer<String> select;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private List<LetterModel> models;

    ClosedLetterSelectorScreen(BookAndLetterScreen parent, List<LetterModel> models, Consumer<String> select) {
        super(parent, Component.translatable("ui.veiled.letters"));
        this.parent = parent;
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
            addRenderableWidget(Button.builder(Component.translatable("letter.veiled.envelope."
                + model.kind().name().toLowerCase(Locale.ROOT)), ignored -> {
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
        parent.refreshFromView();
        models = parent.closedModels();
        rebuildWidgets();
    }
}

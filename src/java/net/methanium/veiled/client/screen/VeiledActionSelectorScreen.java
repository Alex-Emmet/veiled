package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A presentation-only selector. The parent retains all decision state. */
final class VeiledActionSelectorScreen extends Screen implements LiveVeiledScreen {
    record Control(Component label, Component tooltip, boolean enabled, Runnable action) {}
    private final VeiledScreen parent;
    private final Supplier<List<List<Control>>> controls;
    private int page;
    private int pageCount;

    VeiledActionSelectorScreen(VeiledScreen parent, Supplier<List<List<Control>>> controls) {
        super(Component.translatable("gui.veiled.actions"));
        this.parent = parent;
        this.controls = controls;
    }

    @Override protected void init() {
        var entries = controls.get();
        var paginated = VeiledActionLayout.paginate(entries, Math.max(40, height - 90),
            group -> group.size() * VeiledActionLayout.ACTION_HEIGHT);
        int pages = Math.max(1, paginated.size());
        pageCount = pages;
        page = Math.clamp(page, 0, pages - 1);
        int buttonWidth = Math.min(300, width - 16);
        int x = (width - buttonWidth) / 2;
        int y = 36;
        if (!paginated.isEmpty()) for (var group : paginated.get(page)) {
            for (var entry : group) {
                var button = addRenderableWidget(Button.builder(entry.label(), ignored -> {
                    minecraft.gui.setScreen(parent);
                    entry.action().run();
                }).bounds(x, y, buttonWidth, 20).build());
                button.active = entry.enabled();
                button.setTooltip(Tooltip.create(entry.tooltip()));
                y += VeiledActionLayout.ACTION_HEIGHT;
            }
            y += VeiledActionLayout.ACTION_GAP;
        }
        if (page > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored -> {
            page--; rebuildWidgets();
        }).bounds(x, height - 48, 70, 20).build());
        if (page + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored -> {
            page++; rebuildWidgets();
        }).bounds(x + buttonWidth - 70, height - 48, 70, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), ignored -> onClose())
            .bounds(x, height - 24, buttonWidth, 20).build());
    }

    @Override public void refreshFromView() { parent.refreshFromView(); rebuildWidgets(); }
    @Override public void actionRejected(String action) { parent.actionRejected(action); rebuildWidgets(); }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int x, int y, float delta) {
        super.extractRenderState(graphics, x, y, delta);
        VeiledScreenText.title(graphics, font, Component.translatable("gui.veiled.action_page", page + 1, pageCount), width);
    }
}

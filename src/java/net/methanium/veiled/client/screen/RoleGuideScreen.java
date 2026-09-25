package net.methanium.veiled.client.screen;

import java.util.Comparator;
import java.util.List;

import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.network.view.RoleGuideEntryView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RoleGuideScreen extends VeiledSubScreen {
    private static final int PAGE_SIZE = 9;
    private final int page;

    public RoleGuideScreen(Screen back, int page) {
        super(back, Component.translatable("screen.veiled.role_guide"));
        this.page = page;
    }

    @Override
    protected void init() {
        var view = ClientGameState.view();
        if (view == null) return;
        List<RoleGuideEntryView> entries = view.roleGuide().stream()
            .sorted(Comparator.comparingInt((RoleGuideEntryView entry) -> entry.ownRole() ? -1 : entry.category().ordinal())
                .thenComparing(entry -> Component.translatable(entry.role().name()).getString(),
                    String.CASE_INSENSITIVE_ORDER))
            .toList();
        int safePage = Math.max(0, Math.min(page, Math.max(0, (entries.size() - 1) / PAGE_SIZE)));
        int start = safePage * PAGE_SIZE;
        int y = 38;
        for (int index = start; index < Math.min(entries.size(), start + PAGE_SIZE); index++) {
            RoleGuideEntryView entry = entries.get(index);
            String category = entry.ownRole() ? "screen.veiled.role_guide.own" : switch (entry.category()) {
                case KNOWN -> "screen.veiled.role_guide.known";
                case POSSIBLE -> "screen.veiled.role_guide.possible";
                case EXISTING -> "screen.veiled.role_guide.existing";
            };
            addRenderableWidget(Button.builder(Component.translatable(category, Component.translatable(entry.role().name()))
                    , ignored ->
                    minecraft.gui.setScreen(new RoleInfoScreen(this, entry.role())))
                .bounds(width / 2 - 145, y, 290, 20).build());
            y += 22;
        }
        int pages = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (safePage > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored ->
            minecraft.gui.setScreen(new RoleGuideScreen(backScreen(), safePage - 1)))
            .bounds(width / 2 - 145, y, 140, 20).build());
        if (safePage + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored ->
            minecraft.gui.setScreen(new RoleGuideScreen(backScreen(), safePage + 1)))
            .bounds(width / 2 + 5, y, 140, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    @Override
    public void refreshFromView() { clearWidgets(); init(); }
}

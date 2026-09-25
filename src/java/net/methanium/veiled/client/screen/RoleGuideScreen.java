package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.network.view.RoleGuideCategory;
import net.methanium.veiled.network.view.RoleGuideEntryView;
import net.minecraft.ChatFormatting;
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
        List<RoleGuideRow> rows = rows(view);
        int pages = Math.max(1, (rows.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int safePage = Math.max(0, Math.min(page, pages - 1));
        int y = 38;
        for (int index = safePage * PAGE_SIZE; index < Math.min(rows.size(), (safePage + 1) * PAGE_SIZE); index++) {
            RoleGuideRow row = rows.get(index);
            if (row instanceof RoleGuideHeader header) {
                addRenderableWidget(Button.builder(header.title(), ignored -> {})
                    .bounds(width / 2 - 145, y, 290, 18).build());
            } else if (row instanceof RoleGuideRoleRow roleRow) {
                RoleGuideEntryView entry = roleRow.entry();
                Component label = Component.translatable(entry.role().name());
                if (entry.ownRole()) label = label.copy().withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
                addRenderableWidget(Button.builder(label, ignored -> minecraft.gui.setScreen(new RoleInfoScreen(this, entry.role())))
                    .bounds(width / 2 - 145, y, 290, 20).build());
            }
            y += 22;
        }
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

    private List<RoleGuideRow> rows(net.methanium.veiled.network.view.PlayerGameView view) {
        List<RoleGuideRow> result = new ArrayList<>();
        view.roleGuide().stream().filter(RoleGuideEntryView::ownRole).findFirst().ifPresent(entry -> {
            result.add(new RoleGuideHeader(Component.translatable("screen.veiled.role_guide.section.own")));
            result.add(new RoleGuideRoleRow(entry));
        });
        appendSection(result, view.roleGuide(), RoleGuideCategory.GRIMOIRE, "screen.veiled.role_guide.section.grimoire");
        appendSection(result, view.roleGuide(), RoleGuideCategory.POSSIBLE, "screen.veiled.role_guide.section.possible");
        appendSection(result, view.roleGuide(), RoleGuideCategory.EXISTING, "screen.veiled.role_guide.section.existing");
        return List.copyOf(result);
    }

    private void appendSection(List<RoleGuideRow> rows, List<RoleGuideEntryView> entries,
            RoleGuideCategory category, String headingKey) {
        List<RoleGuideEntryView> section = entries.stream().filter(entry -> !entry.ownRole())
            .filter(entry -> entry.category() == category)
            .sorted(Comparator.comparing(entry -> Component.translatable(entry.role().name()).getString(),
                String.CASE_INSENSITIVE_ORDER)).toList();
        if (section.isEmpty()) return;
        rows.add(new RoleGuideHeader(Component.translatable(headingKey)));
        section.stream().map(RoleGuideRoleRow::new).forEach(rows::add);
    }

    @Override
    public void refreshFromView() { clearWidgets(); init(); }
}

sealed interface RoleGuideRow permits RoleGuideHeader, RoleGuideRoleRow {}
record RoleGuideHeader(Component title) implements RoleGuideRow {}
record RoleGuideRoleRow(RoleGuideEntryView entry) implements RoleGuideRow {}

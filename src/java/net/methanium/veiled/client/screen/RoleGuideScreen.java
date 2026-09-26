package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.network.view.RoleGuideCategory;
import net.methanium.veiled.network.view.RoleGuideEntryView;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RoleGuideScreen extends VeiledSubScreen {
    private final int page;
    private final List<RenderedHeading> headings = new ArrayList<>();

    private record RenderedHeading(Component text, int y) {}

    public RoleGuideScreen(Screen back, int page) {
        super(back, Component.translatable("screen.veiled.role_guide"));
        this.page = page;
    }

    @Override
    protected void init() {
        var view = ClientGameState.view();
        if (view == null) return;
        headings.clear();
        List<RoleGuideRow> rows = rows(view);
        int listTop = 38;
        int navigationY = height - 68;
        int backY = height - 44;
        int listBottom = navigationY - 6;
        int pageSize = Math.max(2, (listBottom - listTop) / 22);
        List<List<RoleGuideRow>> pages = pages(rows, pageSize);
        int pageCount = pages.size();
        int safePage = Math.max(0, Math.min(page, pageCount - 1));
        int y = listTop;
        Button registrationHelp = Button.builder(Component.literal("i"), ignored -> {})
            .bounds(width / 2 + 127, 16, 18, 18).build();
        registrationHelp.setTooltip(Tooltip.create(Component.translatable("screen.veiled.role.registration_help")));
        addRenderableWidget(registrationHelp);
        for (RoleGuideRow row : pages.get(safePage)) {
            if (row instanceof RoleGuideHeader header) {
                headings.add(new RenderedHeading(header.title(), y + 4));
            } else if (row instanceof RoleGuideRoleRow roleRow) {
                RoleGuideEntryView entry = roleRow.entry();
                Component label = net.methanium.veiled.client.VeiledRoleText.roleName(entry.role());
                if (entry.category() == RoleGuideCategory.POSSIBLE && entry.role().id().equals("drunk")) {
                    label = Component.literal("! ").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
                        .append(label);
                }
                if (entry.ownRole()) label = label.copy().withStyle(ChatFormatting.BOLD);
                addRenderableWidget(Button.builder(label, ignored -> minecraft.gui.setScreen(new RoleInfoScreen(this, entry.role())))
                    .bounds(width / 2 - 145, y, 290, 20).build());
            }
            y += 22;
        }
        if (safePage > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored ->
            minecraft.gui.setScreen(new RoleGuideScreen(backScreen(), safePage - 1)))
            .bounds(width / 2 - 145, navigationY, 140, 20).build());
        if (safePage + 1 < pageCount) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored ->
            minecraft.gui.setScreen(new RoleGuideScreen(backScreen(), safePage + 1)))
            .bounds(width / 2 + 5, navigationY, 140, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds(width / 2 - 100, backY, 200, 20).build());
    }

    private List<List<RoleGuideRow>> pages(List<RoleGuideRow> rows, int pageSize) {
        List<List<RoleGuideRow>> result = new ArrayList<>();
        List<RoleGuideRow> current = new ArrayList<>();
        for (RoleGuideRow row : rows) {
            boolean orphanHeader = row instanceof RoleGuideHeader && current.size() == pageSize - 1;
            if (current.size() >= pageSize || orphanHeader) {
                result.add(List.copyOf(current));
                current.clear();
            }
            current.add(row);
        }
        if (!current.isEmpty()) result.add(List.copyOf(current));
        if (result.isEmpty()) result.add(List.of());
        return List.copyOf(result);
    }

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX,
            int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        for (RenderedHeading heading : headings) {
            graphics.text(font, heading.text(), width / 2 - 145, heading.y(), 0xFFFFFFFF, true);
        }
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
            .sorted(Comparator.comparing((RoleGuideEntryView entry) -> category == RoleGuideCategory.POSSIBLE
                    && entry.role().id().equals("drunk") ? 0 : 1)
                .thenComparing(entry -> Component.translatable(entry.role().name()).getString(),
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

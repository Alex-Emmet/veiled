package net.methanium.veiled.client.screen.setup.dashboard;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.widgets.VerticalScrollState;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.network.view.setup.room.SetupIssueDestination;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

public final class SetupIssuesScreen extends SetupScreen implements MatchSetupViewConsumer {
    private final VerticalScrollState scroll = new VerticalScrollState();
    private final List<Line> lines = new ArrayList<>();
    private record Line(FormattedCharSequence text, int y, int color) {}
    private int contentHeight;
    public SetupIssuesScreen(Screen back) { super(back, Component.translatable("screen.veiled.setup.issues")); }
    @Override public void refreshFromView() { refreshFromMatchSetup(); }
    @Override public void refreshFromMatchSetup() { clearWidgets(); init(); }
    private int bottom() { return SetupLayout.viewportBottom(height); }
    @Override protected void init() {
        lines.clear();
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width), y = 32 - scroll.offset();
        var view = ClientSetupSnapshotState.match();
        if (view != null) for (String group : List.of("participants", "map", "roles", "settings", "server")) {
            var issues = view.issues().stream().filter(issue -> group(issue.destination()).equals(group))
                .sorted(java.util.Comparator.comparing(issue -> issue.severity() != net.methanium.veiled.map.validation.IssueSeverity.ERROR)).toList();
            if (issues.isEmpty()) continue;
            lines.add(new Line(Component.translatable("screen.veiled.setup.group." + group).getVisualOrderText(), y, 0xFFFFCC66)); y += 16;
            for (var issue : issues) {
                int textWidth = SetupIssueNavigation.canOpen(issue) ? w - 56 : w;
                for (var line : font.split(MatchSetupIssueText.message(issue), Math.max(1, textWidth))) {
                    lines.add(new Line(line, y, issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR ? 0xFFFF5555 : 0xFFFFFF55));
                    y += font.lineHeight + 2;
                }
                if (SetupIssueNavigation.canOpen(issue)) {
                    int buttonY = y;
                    Button fix = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.match_setup.fix"),
                        ignored -> SetupIssueNavigation.open(this, issue)).bounds(x, buttonY, Math.min(w, 80), 20).build());
                    fix.visible = buttonY >= 32 && buttonY + 20 <= bottom(); y += 24;
                }
                y += 10;
            }
        }
        contentHeight = y + scroll.offset() - 32;
        int old = scroll.offset(); scroll.clamp(contentHeight, Math.max(0, bottom() - 32));
        if (old != scroll.offset()) { clearWidgets(); init(); return; }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(x, SetupLayout.footerY(height), w, 20).build());
    }
    private static String group(SetupIssueDestination destination) {
        return switch (destination) {
            case PARTICIPANTS -> "participants";
            case MAP_SELECTION, MAP_MAINTENANCE -> "map";
            case ROLES, PRESET_SELECTION -> "roles";
            case GAME_SETTING -> "settings";
            case RUNTIME, NONE -> "server";
        };
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (y >= 32 && y < bottom() && scroll.scroll(vertical, contentHeight, Math.max(0, bottom() - 32))) {
            refreshFromMatchSetup(); return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.enableScissor(SetupLayout.left(width), 32, SetupLayout.right(width), bottom());
        for (var line : lines) graphics.text(font, line.text(), SetupLayout.left(width), line.y(), line.color(), false);
        graphics.disableScissor();
    }
}

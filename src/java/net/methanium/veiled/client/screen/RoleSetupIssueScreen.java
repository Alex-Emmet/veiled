package net.methanium.veiled.client.screen;

import java.util.List;

import net.methanium.veiled.network.view.RoleSetupIssueView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RoleSetupIssueScreen extends SetupScreen {
    private final Screen parent;
    private final List<RoleSetupIssueView> issues;
    private int page;
    private final VerticalScrollState scroll = new VerticalScrollState();

    public RoleSetupIssueScreen(Screen parent, List<RoleSetupIssueView> issues, int page) {
        super(parent, Component.translatable("screen.veiled.roster_setup.issue_details"));
        this.parent = parent;
        this.issues = issues.stream().sorted(java.util.Comparator.comparing((RoleSetupIssueView issue) ->
            issue.severity() != net.methanium.veiled.network.view.RoleSetupIssueSeverity.ERROR)
            .thenComparing(RoleSetupIssueView::code)).toList();
        this.page = Math.max(0, Math.min(page, issues.size() - 1));
    }

    @Override
    protected void init() {
        if (page > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored -> {
            page--;
            scroll.clamp(0, 0);
            clearWidgets();
            init();
        }).bounds(width / 2 - 105, height - 34, 100, 20).build());
        if (page + 1 < issues.size()) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored -> {
            page++;
            scroll.clamp(0, 0);
            clearWidgets();
            init();
        }).bounds(width / 2 + 5, height - 34, 100, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> minecraft.gui.setScreen(parent))
            .bounds(width / 2 - 50, height - 58, 100, 20).build());
    }

    @Override public void refreshFromView() {}

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (issues.isEmpty()) return;
        RoleSetupIssueView issue = issues.get(page);
        scroll.clamp(contentHeight(), viewportHeight());
        int left = (width - contentWidth()) / 2;
        graphics.enableScissor(left, 32, left + contentWidth(), height - 86);
        int y = 32 - scroll.offset();
        int titleColor = switch (issue.severity()) {
            case ERROR -> 0xFFFF5555;
            case WARNING -> 0xFFFFFF55;
        };
        for (var line : font.split(issueTitle(issue), contentWidth())) {
            graphics.text(font, line, left, y, titleColor, false);
            y += font.lineHeight + 2;
        }
        y += 8;
        for (var line : font.split(net.methanium.veiled.client.RoleSetupIssueText.message(issue), contentWidth())) {
            graphics.text(font, line, left, y, 0xFFFFFFFF, false);
            y += font.lineHeight + 2;
        }
        graphics.disableScissor();
        graphics.text(font, Component.literal((page + 1) + "/" + issues.size()), width / 2 - 10, height - 72, 0xFFAAAAAA, false);
    }

    private int contentWidth() { return SetupLayout.contentWidth(width); }
    private int viewportHeight() { return Math.max(0, height - 118); }

    private Component issueTitle(RoleSetupIssueView issue) {
        String severityKey = switch (issue.severity()) {
            case ERROR -> "screen.veiled.setup.severity.error";
            case WARNING -> "screen.veiled.setup.severity.warning";
        };
        return Component.translatable(severityKey).append(": ")
            .append(Component.translatable("validation.veiled." + issue.code() + ".title"));
    }

    private int contentHeight() {
        if (issues.isEmpty()) return 0;
        var issue = issues.get(page);
        return (font.split(issueTitle(issue), contentWidth()).size()
            + font.split(net.methanium.veiled.client.RoleSetupIssueText.message(issue), contentWidth()).size())
            * (font.lineHeight + 2) + 8;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return scroll.scroll(vertical, contentHeight(), viewportHeight()) || super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

}

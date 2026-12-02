package net.methanium.veiled.client.screen.setup.roster;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.setup.dashboard.SetupLayout;
import net.methanium.veiled.client.screen.setup.dashboard.SetupScreen;

import net.methanium.veiled.client.screen.widgets.VerticalScrollState;

import java.util.List;

import net.methanium.veiled.network.view.setup.roster.RoleSetupIssueView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RoleSetupIssueScreen extends SetupScreen {
    private final Screen parent;
    private List<RoleSetupIssueView> issues;
    private final String roleId;
    private RoleIssueKey selected;
    private boolean resolved;
    private int page;
    private final VerticalScrollState scroll = new VerticalScrollState();

    public RoleSetupIssueScreen(Screen parent, List<RoleSetupIssueView> issues, int page) {
        this(parent, issues, page, null);
    }

    public RoleSetupIssueScreen(Screen parent, List<RoleSetupIssueView> issues, int page, String roleId) {
        super(parent, Component.translatable("screen.veiled.roster_setup.issue_details"));
        this.parent = parent;
        this.roleId = roleId;
        this.issues = issues.stream().sorted(java.util.Comparator.comparing((RoleSetupIssueView issue) ->
            issue.severity() != net.methanium.veiled.network.view.setup.roster.RoleSetupIssueSeverity.ERROR)
            .thenComparing(RoleSetupIssueView::code)).toList();
        this.page = Math.max(0, Math.min(page, this.issues.size() - 1));
        selected = this.issues.isEmpty() ? null : RoleIssueKey.of(this.issues.get(this.page));
    }

    @Override
    protected void init() {
        if (!resolved && page > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored -> changePage(-1))
            .bounds(width / 2 - 105, height - 34, 100, 20).build());
        if (!resolved && page + 1 < issues.size()) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored -> changePage(1))
            .bounds(width / 2 + 5, height - 34, 100, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> minecraft.gui.setScreen(parent))
            .bounds(width / 2 - 50, height - 58, 100, 20).build());
    }

    private void changePage(int delta) {
        page += delta;
        selected = RoleIssueKey.of(issues.get(page));
        scroll.clamp(0, 0);
        clearWidgets();
        init();
    }

    @Override public void refreshFromView() {
        var model = net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel.get();
        var view = model.rosterView();
        if (view == null || model.dirty() && model.preview() == null) return;
        issues = view.issues().stream().filter(issue -> roleId == null || issue.affectedPublicRoleIds().contains(roleId))
            .sorted(java.util.Comparator.comparing((RoleSetupIssueView issue) ->
                issue.severity() != net.methanium.veiled.network.view.setup.roster.RoleSetupIssueSeverity.ERROR)
                .thenComparing(RoleSetupIssueView::code)).toList();
        int current = -1;
        for (int i = 0; i < issues.size(); i++) if (RoleIssueKey.of(issues.get(i)).equals(selected)) { current = i; break; }
        resolved = selected != null && current < 0;
        if (current >= 0) page = current;
        clearWidgets();
        init();
    }

    private record RoleIssueKey(String code, List<String> arguments, List<String> subjects) {
        static RoleIssueKey of(RoleSetupIssueView issue) {
            return new RoleIssueKey(issue.code(), issue.arguments(), issue.affectedPublicRoleIds());
        }
    }

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        var model = net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel.get();
        if (model.dirty() && model.preview() == null) {
            graphics.text(font, Component.translatable("screen.veiled.roster_setup.checking"),
                (width - contentWidth()) / 2, 32, 0xFFFFFFFF, false);
            return;
        }
        if (resolved || issues.isEmpty()) {
            graphics.text(font, Component.translatable("screen.veiled.roster_setup.issue_resolved"),
                (width - contentWidth()) / 2, 32, 0xFFFFFFFF, false);
            return;
        }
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
        for (var line : font.split(net.methanium.veiled.client.setup.RoleSetupIssueText.message(issue), contentWidth())) {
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
            + font.split(net.methanium.veiled.client.setup.RoleSetupIssueText.message(issue), contentWidth()).size())
            * (font.lineHeight + 2) + 8;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return scroll.scroll(vertical, contentHeight(), viewportHeight()) || super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

}

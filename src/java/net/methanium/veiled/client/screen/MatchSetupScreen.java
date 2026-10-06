package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientMatchSetupState;
import net.methanium.veiled.config.VeiledTicks;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.payload.RequestMatchSetupPayload;
import net.methanium.veiled.network.payload.StartMatchPayload;
import net.methanium.veiled.network.view.MatchSetupIssueView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class MatchSetupScreen extends Screen implements MatchSetupViewConsumer, MatchSetupOwnedScreen {
    private Button start;
    private long refreshTicks;
    private int issuePage;
    private boolean starting;
    private final VerticalScrollState scroll = new VerticalScrollState();
    public MatchSetupScreen() { super(Component.translatable("screen.veiled.match_setup")); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void refreshFromMatchSetup() { clearWidgets(); init(); }
    public void startRejected() { starting = false; refreshFromMatchSetup(); }

    private int rowY(int row) { return (row < 2 ? 46 + row * 52 : 150 + (row - 2) * 32) - scroll.offset(); }
    private int contentHeight() { return 224 + (ClientMatchSetupState.view().issues().isEmpty() ? 0 : 90); }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (ClientMatchSetupState.view() != null && scroll.scroll(vertical, contentHeight(), Math.max(0, height - 118))) {
            refreshFromMatchSetup(); return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }
    @Override protected void init() {
        var view = ClientMatchSetupState.view();
        if (view == null) return;
        scroll.clamp(contentHeight(), Math.max(0, height - 118));
        addEditor(0, "edit", () -> new RosterSetupScreen(this), true);
        addEditor(1, "change", () -> new MapSelectionScreen(this), true);
        boolean hasMap = view.selectedMap() != null;
        addEditor(2, "edit", () -> GameSettingListScreen.timing(this), hasMap);
        addEditor(3, "edit", () -> GameSettingListScreen.rules(this), hasMap);
        addEditor(4, "edit", () -> new AdvancedSettingsScreen(this), hasMap);
        int pages = Math.max(1, view.issues().size());
        issuePage = Math.min(issuePage, pages - 1);
        if (!view.issues().isEmpty()) {
            var issue = view.issues().get(issuePage);
            var editor = screenForIssue(issue);
            if (editor != null) {
                var fix = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.match_setup.fix"),
                    ignored -> minecraft.gui.setScreen(editor)).bounds(width / 2 + 114, 274 - scroll.offset(), 36, 20).build());
                fix.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                    Component.translatable("tooltip.veiled.match_setup.fix")));
                fix.visible = fix.getY() >= 44 && fix.getY() + 20 <= height - 74;
            }
            if (issuePage > 0) {
                Button previous = addRenderableWidget(Button.builder(Component.literal("<"),
                    ignored -> { issuePage--; refreshFromMatchSetup(); }).bounds(width / 2 - 150, height - 66, 24, 20).build());
                previous.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                    Component.translatable("tooltip.veiled.validation.previous")));
            }
            if (issuePage + 1 < pages) {
                Button next = addRenderableWidget(Button.builder(Component.literal(">"),
                    ignored -> { issuePage++; refreshFromMatchSetup(); }).bounds(width / 2 + 126, height - 66, 24, 20).build());
                next.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                    Component.translatable("tooltip.veiled.validation.next")));
            }
        }
        start = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.match_setup.start"), ignored -> {
            var current = ClientMatchSetupState.view();
            if (current == null || !current.ready() || starting) return;
            starting = true; start.active = false; ClientPlayNetworking.send(new StartMatchPayload());
        }).bounds(width / 2 - 150, height - 34, 196, 20).build());
        start.active = view.ready() && !starting;
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(width / 2 + 54, height - 34, 96, 20).build());
    }

    private void addEditor(int row, String label, java.util.function.Supplier<Screen> editor, boolean active) {
        var button = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.match_setup." + label),
            ignored -> minecraft.gui.setScreen(editor.get())).bounds(width / 2 + 82, rowY(row), 68, 20).build());
        button.active = active;
        button.visible = button.getY() >= 44 && button.getY() + 20 <= height - 74;
    }

    private Screen screenForIssue(MatchSetupIssueView issue) {
        if (issue.path().equals("roster")) return new RosterSetupScreen(this);
        if (issue.path().equals("config") || issue.path().equals("gameConfig")) return ClientMatchSetupState.view().selectedMap() == null
            ? new MapSelectionScreen(this) : new GameSettingsHubScreen(this);
        if (issue.code().startsWith("map.") && !issue.path().equals("runtime")) return new MapSelectionScreen(this);
        return null;
    }

    @Override public void tick() {
        super.tick();
        if (++refreshTicks >= VeiledTicks.SECOND) {
            refreshTicks = 0; ClientPlayNetworking.send(new RequestMatchSetupPayload());
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        VeiledScreenText.title(graphics, font, title, width);
        var view = ClientMatchSetupState.view();
        if (view == null) return;
        int left = width / 2 - 150;
        graphics.text(font, Component.translatable("screen.veiled.match_setup.players").append(": " + view.roster().playerCount()), left, 28, 0xFFFFFFFF, false);
        var roster = view.roster();
        var map = view.selectedMap();
        graphics.enableScissor(left, 44, left + 300, height - 74);
        String[] labels = { "roster", "map", "timing", "rules", "advanced" };
        Component[] summaries = {
            Component.translatable(roster.valid() ? "screen.veiled.match_setup.valid" : "screen.veiled.match_setup.invalid"),
            map == null ? Component.translatable("command.veiled.none") : Component.literal(map.displayName()),
            overrideSummary(view.timingOverrideCount()), overrideSummary(view.ruleOverrideCount()), overrideSummary(view.advancedOverrideCount())
        };
        for (int i = 0; i < labels.length; i++) {
            graphics.text(font, Component.translatable("screen.veiled.match_setup." + labels[i]), left, rowY(i), 0xFFFFFFFF, false);
            graphics.text(font, font.plainSubstrByWidth(summaries[i].getString(), 226), left, rowY(i) + 11, 0xFFAAAAAA, false);
        }
        Component rosterDetails = Component.translatable("screen.veiled.match_setup.roster_summary", roster.villagers(),
            roster.burdeners(), roster.accomplices(), roster.instigators(), roster.possibleRoleCount());
        graphics.text(font, Component.literal(roster.sourcePresetId() == null
            ? Component.translatable("screen.veiled.roster_setup.custom").getString() : roster.sourcePresetId()), left, rowY(0) + 22, 0xFFAAAAAA, false);
        graphics.text(font, font.plainSubstrByWidth(rosterDetails.getString(), 300), left, rowY(0) + 33, 0xFFAAAAAA, false);
        if (mouseY >= 44 && mouseY < height - 74 && mouseY >= rowY(0) && mouseY < rowY(0) + 44)
            graphics.setTooltipForNextFrame(font, rosterDetails, mouseX, mouseY);
        if (map != null) graphics.text(font, Component.translatable("screen.veiled.match_setup.map_summary", map.playerSlots(), map.executionPositions(),
            Component.translatable(map.compatible() ? "screen.veiled.map_selection.compatible" : "screen.veiled.map_selection.incompatible")), left, rowY(1) + 22, 0xFFAAAAAA, false);
        if (map != null && mouseY >= 44 && mouseY < height - 74 && mouseY >= rowY(1) && mouseY < rowY(1) + 25) graphics.setTooltipForNextFrame(font,
            Component.translatable("screen.veiled.match_setup.map_summary", map.playerSlots(), map.executionPositions(),
                Component.translatable(map.compatible() ? "screen.veiled.map_selection.compatible" : "screen.veiled.map_selection.incompatible")), mouseX, mouseY);
        graphics.text(font, Component.translatable(view.ready() ? "screen.veiled.match_setup.ready" : "screen.veiled.match_setup.not_ready"),
            left, 252 - scroll.offset(), view.ready() ? 0xFF55FF55 : 0xFFFF5555, false);
        if (!view.issues().isEmpty()) {
            var issue = view.issues().get(Math.min(issuePage, view.issues().size() - 1));
            int y = 274 - scroll.offset();
            int lines = 6;
            var text = MatchSetupIssueText.message(issue);
            for (var line : font.split(text, 258).stream().limit(lines).toList()) {
                graphics.text(font, line, left, y, issue.severity() == IssueSeverity.ERROR ? 0xFFFF5555 : 0xFFFFFF55, false);
                y += font.lineHeight;
            }
            if (mouseY >= 44 && mouseY >= 274 - scroll.offset() && mouseY < height - 74) graphics.setTooltipForNextFrame(font, text, mouseX, mouseY);
        }
        graphics.disableScissor();
        if (!view.issues().isEmpty()) graphics.text(font, Component.literal((issuePage + 1) + " / " + view.issues().size()),
            width / 2 - 20, height - 60, 0xFFAAAAAA, false);
    }

    private static Component overrideSummary(int count) {
        return Component.translatable(count == 0 ? "screen.veiled.match_setup.map_defaults" : "screen.veiled.match_setup.custom_count", count);
    }
}

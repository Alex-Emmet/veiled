package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.network.view.RoleSetupIssueView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RoleSetupIssueScreen extends Screen {
    private final Screen parent;
    private final List<RoleSetupIssueView> issues;
    private int page;

    public RoleSetupIssueScreen(Screen parent, List<RoleSetupIssueView> issues, int page) {
        super(Component.translatable("screen.veiled.roster_setup.issue_details"));
        this.parent = parent;
        this.issues = List.copyOf(issues);
        this.page = Math.max(0, Math.min(page, issues.size() - 1));
    }

    @Override
    protected void init() {
        if (page > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored -> {
            page--;
            clearWidgets();
            init();
        }).bounds(width / 2 - 105, height - 34, 100, 20).build());
        if (page + 1 < issues.size()) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored -> {
            page++;
            clearWidgets();
            init();
        }).bounds(width / 2 + 5, height - 34, 100, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> minecraft.gui.setScreen(parent))
            .bounds(width / 2 - 50, height - 58, 100, 20).build());
    }

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (issues.isEmpty()) return;
        RoleSetupIssueView issue = issues.get(page);
        graphics.text(font, Component.literal(issue.code()), width / 2 - 150, 28, 0xFFFFCC66, false);
        int y = 50;
        for (String line : wrap(issue.message(), Math.min(300, width - 40))) {
            graphics.text(font, Component.literal(line), width / 2 - 150, y, 0xFFFFFFFF, false);
            y += font.lineHeight + 2;
        }
        graphics.text(font, Component.literal((page + 1) + "/" + issues.size()), width / 2 - 10, height - 48, 0xFFAAAAAA, false);
    }

    private List<String> wrap(String text, int maximumWidth) {
        List<String> lines = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String word : text.split("\\s+")) {
            String candidate = current.isEmpty() ? word : current + " " + word;
            if (!current.isEmpty() && font.width(candidate) > maximumWidth) {
                lines.add(current.toString());
                current = new StringBuilder(word);
            } else {
                if (!current.isEmpty()) current.append(' ');
                current.append(word);
            }
        }
        if (!current.isEmpty()) lines.add(current.toString());
        return lines;
    }
}

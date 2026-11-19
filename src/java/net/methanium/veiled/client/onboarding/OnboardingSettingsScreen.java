package net.methanium.veiled.client.onboarding;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class OnboardingSettingsScreen extends Screen {
    private final Screen parent;

    public OnboardingSettingsScreen(Screen parent) {
        super(Component.translatable("onboarding.veiled.settings"));
        this.parent = parent;
    }

    @Override protected void init() {
        int width = Math.min(280, this.width - 16);
        int left = (this.width - width) / 2;
        int y = 28;
        for (String setting : new String[] {"enabled", "narrationEnabled", "subtitlesEnabled", "guidedNavigationEnabled"}) {
            var button = addRenderableWidget(Button.builder(label(setting), ignored -> {
                ClientOnboarding.preference(setting, !ClientOnboarding.preference(setting));
                rebuildWidgets();
            }).bounds(left, y, width, 20).build());
            if (setting.equals("narrationEnabled")) {
                button.active = false;
                button.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("onboarding.veiled.unavailable")));
            }
            y += 24;
        }
        addRenderableWidget(Button.builder(Component.translatable("onboarding.veiled.replay"), ignored -> {
            ClientOnboarding.requestReplay();
            onClose();
        }).bounds(left, y, width, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.translatable("onboarding.veiled.reset"), ignored ->
            minecraft.gui.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(confirmed -> {
                if (confirmed) ClientOnboarding.resetProgress();
                minecraft.gui.setScreen(this);
            }, Component.translatable("onboarding.veiled.reset"), Component.translatable("onboarding.veiled.reset_confirm"))))
            .bounds(left, y, width, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), ignored -> onClose())
            .bounds(left, y, width, 20).build());
    }

    private Component label(String setting) {
        return Component.translatable("onboarding.veiled.preference", Component.translatable("onboarding.veiled." + setting),
            Component.translatable(ClientOnboarding.preference(setting) ? "options.on" : "options.off"));
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        net.methanium.veiled.client.screen.VeiledScreenText.title(graphics, font, title, width);
        if (OnboardingTriggers.PROGRESS.resetFailed()) {
            var lines = font.split(Component.translatable("onboarding.veiled.reset_failed"), Math.max(1, width - 8));
            int y = Math.max(0, height - lines.size() * font.lineHeight - 4);
            for (var line : lines) {
                graphics.text(font, line, Math.max(4, (width - font.width(line)) / 2), y, 0xFFFF7777, false);
                y += font.lineHeight;
            }
        }
    }
}

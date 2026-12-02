package net.methanium.veiled.client.onboarding;

import java.util.List;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

final class OnboardingCaptionControls {
    private final Screen screen;
    private final Button later;
    private final Button understood;
    private final Button help;
    private final List<Button> buttons;
    private OnboardingRuntime owner;
    private long generation;

    OnboardingCaptionControls(Screen screen) {
        this.screen = screen;
        later = Button.builder(Component.translatable("key.veiled.onboarding_skip"), button -> {
            if (current()) ClientOnboarding.dismiss();
        }).build();
        understood = Button.builder(Component.translatable("onboarding.veiled.understood"), button -> {
            if (current()) ClientOnboarding.acknowledge();
        }).build();
        help = Button.builder(Component.translatable("onboarding.veiled.help"), button -> {
            if (current()) ClientOnboarding.openHelp(screen, owner.active);
        }).build();
        buttons = List.of(later, understood, help);
        hide();
        install();
    }

    void extract(OnboardingRuntime runtime, GuiGraphicsExtractor graphics, UiRect card, int x, int y, float delta) {
        owner = runtime;
        generation = runtime.presentationGeneration;
        install();
        int count = buttons.size();
        int buttonWidth = Math.max(1, (card.width() - 12 - (count - 1) * 4) / count);
        for (var button : buttons) button.visible = button.active = true;
        for (int index = 0; index < count; index++) {
            var button = buttons.get(index);
            button.setRectangle(buttonWidth, 20, card.left() + 6 + index * (buttonWidth + 4), card.bottom() - 24);
            button.extractRenderState(graphics, x, y, delta);
        }
    }

    void hide() {
        owner = null;
        for (var button : buttons) button.visible = button.active = false;
    }

    int minimumCardWidth(Font font) {
        int labelWidth = buttons.stream().mapToInt(button -> font.width(button.getMessage())).max().orElse(0);
        return 12 + (buttons.size() - 1) * 4 + buttons.size() * (labelWidth + 12);
    }

    private void install() {
        var widgets = Screens.getWidgets(screen);
        for (var button : buttons) if (!widgets.contains(button)) widgets.add(button);
    }

    boolean focused() { return current() && buttons.contains(screen.getFocused()); }

    boolean click(MouseButtonEvent event) {
        if (!current()) return false;
        for (var button : buttons) {
            if (Screens.getWidgets(screen).contains(button) && button.mouseClicked(event, false)) return true;
        }
        return false;
    }

    private boolean current() {
        var runtime = ClientOnboarding.currentRuntime();
        return runtime != null && runtime == owner && runtime.presentationGeneration == generation
            && runtime.active != null && screen == net.minecraft.client.Minecraft.getInstance().gui.screen()
            && OnboardingPolicy.visible(net.minecraft.client.Minecraft.getInstance())
            && ClientOnboarding.activeCurrent(runtime, net.minecraft.client.Minecraft.getInstance());
    }
}

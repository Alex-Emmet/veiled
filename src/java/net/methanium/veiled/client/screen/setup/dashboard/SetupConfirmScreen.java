package net.methanium.veiled.client.screen.setup.dashboard;

import net.methanium.veiled.client.screen.*;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class SetupConfirmScreen extends SetupScreen {
    private final Runnable confirmed;
    private final Component message;
    public SetupConfirmScreen(Screen back, Component title, Runnable confirmed) {
        super(back, Component.translatable("screen.veiled.setup.confirm")); this.confirmed = confirmed; this.message = title;
    }
    @Override public void refreshFromView() {}
    @Override protected void init() {
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width);
        addRenderableWidget(Button.builder(Component.translatable("gui.yes"), ignored -> {
            goBack(); confirmed.run();
        }).bounds(x, SetupLayout.footerY(height), (w - 6) / 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> goBack())
            .bounds(x + (w + 6) / 2, SetupLayout.footerY(height), (w - 6) / 2, 20).build());
    }
    @Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int y = 44;
        for (var line : font.split(message, SetupLayout.contentWidth(width))) {
            graphics.text(font, line, SetupLayout.left(width), y, 0xFFFFFFFF, false); y += font.lineHeight + 3;
        }
    }
}

package net.methanium.veiled.client.observer;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.screen.diagram.ObserverSeating;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

final class ObserverInventoryOpeningScreen extends Screen {
    private final ObserverSeating seating = new ObserverSeating();
    ObserverInventoryOpeningScreen() { super(Component.translatable("screen.veiled.inventory.opening")); }
    @Override protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> onClose())
            .bounds(Math.max(0, width / 2 - 50), 24, Math.min(100, width), 20).build());
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        graphics.centeredText(font, title, width / 2, 8, 0xFFF2E8D2);
        var view = ClientAudienceState.view();
        if (view != null) seating.render(graphics, minecraft, view.match(), null, 8, 48, width - 8, height - 48, x, y);
        super.extractRenderState(graphics, x, y, delta);
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (minecraft.options.keyInventory.matches(event)) { onClose(); return true; }
        return super.keyPressed(event);
    }
    @Override public boolean isPauseScreen() { return false; }
}

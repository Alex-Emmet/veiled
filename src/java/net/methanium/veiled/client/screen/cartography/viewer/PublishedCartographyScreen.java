package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.client.screen.*;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class PublishedCartographyScreen extends Screen {
    private final Screen back;
    private final PublishedCartographyBrowser browser = new PublishedCartographyBrowser(this);
    public PublishedCartographyScreen(Screen back) { super(Component.translatable("screen.veiled.room.maps")); this.back = back; }
    @Override protected void init() { browser.init(width, height); addWidget(browser); }
    @Override public void tick() { browser.tick(); }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) { browser.extractRenderState(g, x, y, delta); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { browser.leave(); minecraft.gui.setScreen(back); }
    @Override public void removed() { browser.leave(); super.removed(); }
}

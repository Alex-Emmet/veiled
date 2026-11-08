package net.methanium.veiled.client.screen;

import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.map.cartography.CartographyDefinition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

public final class MapViewerScreen extends HotbarInventoryScreen<net.minecraft.world.inventory.AbstractContainerMenu> {
    private final CartographyPanel panel;
    private final Screen back;
    public MapViewerScreen() {
        super(Minecraft.getInstance().player.containerMenu, Minecraft.getInstance().player, Component.translatable("screen.veiled.map.title"));
        back = null; panel = new CartographyPanel(this);
    }
    public MapViewerScreen(CartographyDefinition document, String page, CartographyViewSource.WorldPosition position) { this(document, page, position, null); }
    public MapViewerScreen(CartographyDefinition document, String page, CartographyViewSource.WorldPosition position, Screen back) {
        super(Minecraft.getInstance().player.containerMenu, Minecraft.getInstance().player, Component.translatable("screen.veiled.map.title"));
        this.back = back; panel = new CartographyPanel(document, page, position, this, back);
    }
    public static CartographyPanel catalogue(CartographyDefinition document, String digest, Screen back) {
        return CartographyPanel.catalogue(document, digest, back);
    }
    @Override protected void initVeiledWidgets() { panel.init(width, height); addWidget(panel); }
    @Override protected void containerTick() { super.containerTick(); panel.tick(); }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        panel.extractRenderState(g, x, y, delta); super.extractRenderState(g, x, y, delta);
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (HotbarLayout.containsInventoryChrome(event.x(), event.y(), leftPos, topPos, player.getMainArm()))
            return super.mouseClicked(event, twice);
        boolean handled = panel.mouseClicked(event, twice);
        if (handled) { setFocused(panel); setDragging(event.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT); }
        return handled;
    }
    @Override public java.util.Optional<net.minecraft.client.gui.components.events.GuiEventListener> getChildAt(double x, double y) {
        return HotbarLayout.containsInventoryChrome(x, y, leftPos, topPos, player.getMainArm()) ? java.util.Optional.empty() : super.getChildAt(x, y);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) { return panel.mouseDragged(event, dx, dy); }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (HotbarLayout.containsInventoryChrome(event.x(), event.y(), leftPos, topPos, player.getMainArm()))
            return super.mouseReleased(event);
        return panel.mouseReleased(event);
    }
    @Override public boolean mouseScrolled(double x, double y, double h, double v) { return panel.mouseScrolled(x, y, h, v); }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (!(panel.getFocused() instanceof net.minecraft.client.gui.components.EditBox) && VeiledKeyMappings.OPEN_MAP.matches(event)) { onClose(); return true; }
        return panel.keyPressed(event) || super.keyPressed(event);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.gui.setScreen(back); }
}

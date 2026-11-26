package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.inventory.PanelInventoryScreen;

import java.util.function.Function;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class MapViewerScreen extends PanelInventoryScreen<net.minecraft.world.inventory.AbstractContainerMenu> {
    private final CartographyPanel panel;
    private final Screen back;
    public MapViewerScreen() { this(null, CartographyPanel::new); }

    public MapViewerScreen(CartographyDefinition document, String page, CartographyViewSource.WorldPosition position) {
        this(document, page, position, null);
    }

    public MapViewerScreen(CartographyDefinition document, String page, CartographyViewSource.WorldPosition position, Screen back) {
        this(back, screen -> new CartographyPanel(document, page, position, screen, back));
    }

    public MapViewerScreen(CartographyViewSource source, Screen back) {
        this(back, screen -> new CartographyPanel(source, screen, back));
    }

    private MapViewerScreen(Screen back, Function<MapViewerScreen, CartographyPanel> create) {
        super(Minecraft.getInstance().player.containerMenu, Minecraft.getInstance().player, Component.translatable("screen.veiled.map.title"));
        this.back = back;
        panel = create.apply(this);
    }

    public static CartographyPanel catalogue(CartographyDefinition document, String digest, Screen back) {
        return CartographyPanel.catalogue(document, digest, back);
    }
    @Override protected void initVeiledWidgets() { panel.init(width, height); addWidget(panel); }
    @Override protected void containerTick() { super.containerTick(); panel.tick(); }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        panel.extractRenderState(g, x, y, delta); super.extractRenderState(g, x, y, delta);
    }
    @Override protected net.minecraft.client.gui.components.events.GuiEventListener panelInput() { return panel; }
    @Override protected boolean clearPanelDraggingOnRelease() { return false; }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (!(panel.getFocused() instanceof net.minecraft.client.gui.components.EditBox) && VeiledKeyMappings.OPEN_MAP.matches(event)) { onClose(); return true; }
        return panel.keyPressed(event) || super.keyPressed(event);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.gui.setScreen(back); }
    @Override public void removed() { panel.removed(); super.removed(); }
}

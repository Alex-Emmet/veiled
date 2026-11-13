package net.methanium.veiled.client.screen;

import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

public final class BookAndLetterScreen<M extends net.minecraft.world.inventory.AbstractContainerMenu> extends HotbarInventoryScreen<M>
        implements LiveVeiledScreen, BookSurface, net.methanium.veiled.client.VeiledScreenInputPolicy {
    private final Screen back;
    final BookAndLettersPanel panel;
    public BookAndLetterScreen(M menu, Player player) { this(menu, player, null, null); }
    public BookAndLetterScreen(M menu, Player player, Screen back) { this(menu, player, back, null); }
    public BookAndLetterScreen(M menu, Player player, Screen back, LetterKind initialLetter) {
        super(menu, player, Component.translatable("screen.veiled.book_and_letter"));
        this.back = back;
        panel = new BookAndLettersPanel(this, player::getMainArm, ClientGameState::view, initialLetter);
    }
    @Override protected void initVeiledWidgets() {
        net.methanium.veiled.client.ClientTutorialState.observedScreen("book_and_letter");
        panel.init(width, height); addWidget(panel);
    }
    @Override protected void containerTick() { super.containerTick(); panel.tick(); }
    @Override protected void extractVeiledBackground(GuiGraphicsExtractor g, int x, int y, float delta) { panel.extractBackground(g, x, y, delta); }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractRenderState(g, x, y, delta); panel.extractRenderState(g, x, y, delta);
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (HotbarLayout.containsInventoryChrome(event.x(), event.y(), leftPos, topPos, player.getMainArm()))
            return super.mouseClicked(event, doubleClick);
        boolean handled = panel.mouseClicked(event, doubleClick);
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
        setDragging(false); return panel.mouseReleased(event);
    }
    @Override public boolean mouseScrolled(double x, double y, double h, double v) { return panel.mouseScrolled(x, y, h, v); }
    @Override public boolean keyPressed(KeyEvent event) {
        if (!RoomNavigation.editingText(this) && !isInputCaptured()
                && (VeiledKeyMappings.matchesBookAndLetter(event) || minecraft.options.keyInventory.matches(event))) { onClose(); return true; }
        return panel.keyPressed(event) || super.keyPressed(event);
    }
    @Override public void refreshFromView() { panel.refreshFromView(); }
    @Override public void refreshFromView(java.util.Set<net.methanium.veiled.client.UiDomain> changes) { panel.refreshFromView(changes); }
    LetterModel letter(String id) { return panel.letter(id); }
    void openTerm(String id) { panel.openTerm(id); }
    @Override public void onClose() {
        if (back == null) super.onClose();
        else minecraft.gui.setScreen(back);
    }
    @Override public boolean allowMovement() { return true; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void removed() { panel.removed(); super.removed(); }
}

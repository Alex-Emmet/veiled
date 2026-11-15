package net.methanium.veiled.client.screen;

import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

public final class LocalBookAndLetterScreen extends Screen
        implements LiveVeiledScreen, BookSurface, net.methanium.veiled.client.VeiledScreenInputPolicy {
    private final Screen back;
    final BookAndLettersPanel panel;

    public LocalBookAndLetterScreen(Player player, Screen back) { this(player, back, null); }
    public LocalBookAndLetterScreen(Player player, Screen back, LetterKind initialLetter) {
        this(player, back, initialLetter, false);
    }
    private LocalBookAndLetterScreen(Player player, Screen back, LetterKind initialLetter, boolean waitingRoom) {
        super(Component.translatable("screen.veiled.book_and_letter"));
        this.back = back;
        panel = new BookAndLettersPanel(this, player::getMainArm, waitingRoom ? () -> null : ClientGameState::view, initialLetter);
    }
    static LocalBookAndLetterScreen waitingRoom(Player player, Screen back) {
        return new LocalBookAndLetterScreen(player, back, null, true);
    }
    @Override protected void init() {
        net.methanium.veiled.client.ClientTutorialState.observedScreen("book_and_letter");
        panel.init(width, height);
        addWidget(panel);
    }
    @Override public void tick() { panel.tick(); }
    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractBackground(g, x, y, delta);
        panel.extractBackground(g, x, y, delta);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractRenderState(g, x, y, delta);
        panel.extractRenderState(g, x, y, delta);
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        boolean handled = panel.mouseClicked(event, doubleClick);
        if (handled) { setFocused(panel); setDragging(event.button() == 0); }
        return handled;
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) { setDragging(false); return panel.mouseReleased(event); }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) { return panel.mouseDragged(event, dx, dy); }
    @Override public boolean mouseScrolled(double x, double y, double h, double v) { return panel.mouseScrolled(x, y, h, v); }
    @Override public boolean keyPressed(KeyEvent event) {
        if (!RoomNavigation.editingText(this) && !isInputCaptured()
                && (VeiledKeyMappings.matchesBookAndLetter(event) || minecraft.options.keyInventory.matches(event))) { onClose(); return true; }
        return panel.keyPressed(event) || super.keyPressed(event);
    }
    @Override public void refreshFromView() { panel.refreshFromView(); }
    @Override public void refreshFromView(java.util.Set<net.methanium.veiled.client.UiDomain> changes) { panel.refreshFromView(changes); }
    void openTerm(String id) { panel.openTerm(id); }
    @Override public boolean allowMovement() { return true; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.gui.setScreen(back); }
    @Override public void removed() { panel.removed(); super.removed(); }
}

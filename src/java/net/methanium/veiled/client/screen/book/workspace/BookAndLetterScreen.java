package net.methanium.veiled.client.screen.book.workspace;
import net.methanium.veiled.client.screen.book.screen.BookSurface;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterModel;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.screen.inventory.PanelInventoryScreen;

import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

public final class BookAndLetterScreen<M extends net.minecraft.world.inventory.AbstractContainerMenu> extends PanelInventoryScreen<M>
        implements LiveVeiledScreen, BookSurface, net.methanium.veiled.client.VeiledScreenInputPolicy,
        net.methanium.veiled.client.screen.book.BookWorkspaceSurface {
    private final Screen back;
    final BookAndLettersPanel panel;
    @Override public net.methanium.veiled.client.screen.book.BookWorkspaceToken bookWorkspaceToken() { return panel.workspaceToken(); }
    public BookAndLetterScreen(M menu, Player player) { this(menu, player, null, null); }
    public BookAndLetterScreen(M menu, Player player, Screen back) { this(menu, player, back, null); }
    public BookAndLetterScreen(M menu, Player player, Screen back, LetterKind initialLetter) {
        super(menu, player, Component.translatable("screen.veiled.book_and_letter"));
        this.back = back;
        panel = new BookAndLettersPanel(this, player::getMainArm, ClientGameState::view, initialLetter);
    }
    @Override protected void initVeiledWidgets() {
        panel.init(width, height); addWidget(panel);
    }
    @Override protected void containerTick() { super.containerTick(); panel.tick(); }
    @Override protected void extractVeiledBackground(GuiGraphicsExtractor g, int x, int y, float delta) { panel.extractBackground(g, x, y, delta); }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractRenderState(g, x, y, delta); panel.extractRenderState(g, x, y, delta);
    }
    @Override protected net.minecraft.client.gui.components.events.GuiEventListener panelInput() { return panel; }
    @Override protected boolean clearPanelDraggingOnRelease() { return true; }
    @Override public boolean keyPressed(KeyEvent event) {
        if (!RoomNavigation.editingText(this) && !isInputCaptured()
                && (VeiledKeyMappings.matchesBookAndLetter(event) || minecraft.options.keyInventory.matches(event))) { onClose(); return true; }
        return panel.keyPressed(event) || super.keyPressed(event);
    }
    @Override public void refreshFromView() { panel.refreshFromView(); }
    @Override public void refreshFromView(java.util.Set<net.methanium.veiled.client.session.UiDomain> changes) { panel.refreshFromView(changes); }
    LetterModel letter(String id) { return panel.letter(id); }
    public void openTerm(String id) { panel.openTerm(id); }
    @Override public void onClose() {
        if (back == null) super.onClose();
        else minecraft.gui.setScreen(back);
    }
    @Override public boolean allowMovement() { return true; }
    @Override public boolean allowGameplayHotkeys() { return net.methanium.veiled.client.BookGameplayInput.eligible(this); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void removed() { panel.removed(); super.removed(); }
}

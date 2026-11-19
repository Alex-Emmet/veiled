package net.methanium.veiled.client.screen.book.screen;

import java.util.Set;
import java.util.function.Supplier;
import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.client.VeiledScreenInputPolicy;
import net.methanium.veiled.client.screen.LiveVeiledScreen;
import net.methanium.veiled.client.screen.book.reference.BookReferenceContext;
import net.methanium.veiled.client.screen.book.workspace.BookAndLettersPanel;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.client.session.UiDomain;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.HumanoidArm;

public abstract class BookPanelScreen extends Screen implements LiveVeiledScreen, BookSurface, VeiledScreenInputPolicy,
        net.methanium.veiled.client.screen.book.BookWorkspaceSurface {
    protected final BookAndLettersPanel panel;
    @Override public net.methanium.veiled.client.screen.book.BookWorkspaceToken bookWorkspaceToken() { return panel.workspaceToken(); }

    protected BookPanelScreen(Supplier<HumanoidArm> arm, Supplier<PlayerGameView> game,
            LetterKind initialLetter, BookReferenceContext reference) {
        super(Component.translatable("screen.veiled.book_and_letter"));
        panel = reference == null ? new BookAndLettersPanel(this, arm, game, initialLetter)
            : new BookAndLettersPanel(this, arm, game, reference);
    }
    @Override protected void init() {
        panel.init(width, height);
        addWidget(panel);
    }
    @Override public void tick() { panel.tick(); }
    @Override public void extractBackground(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        super.extractBackground(graphics, x, y, delta);
        panel.extractBackground(graphics, x, y, delta);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        super.extractRenderState(graphics, x, y, delta);
        panel.extractRenderState(graphics, x, y, delta);
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        boolean handled = panel.mouseClicked(event, doubleClick);
        if (handled) { setFocused(panel); setDragging(event.button() == InputConstants.MOUSE_BUTTON_LEFT); }
        return handled;
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) { setDragging(false); return panel.mouseReleased(event); }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) { return panel.mouseDragged(event, dx, dy); }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return panel.mouseScrolled(x, y, horizontal, vertical);
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (!RoomNavigation.editingText(this) && !isInputCaptured()
                && (VeiledKeyMappings.matchesBookAndLetter(event) || minecraft.options.keyInventory.matches(event))) { onClose(); return true; }
        return panel.keyPressed(event) || super.keyPressed(event);
    }
    @Override public void refreshFromView() { panel.refreshFromView(); }
    @Override public void refreshFromView(Set<UiDomain> changes) { panel.refreshFromView(changes); }
    public void openTerm(String id) { panel.openTerm(id); }
    @Override public boolean allowMovement() { return true; }
    @Override public boolean allowGameplayHotkeys() { return net.methanium.veiled.client.BookGameplayInput.eligible(this); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void removed() { panel.removed(); super.removed(); }
}

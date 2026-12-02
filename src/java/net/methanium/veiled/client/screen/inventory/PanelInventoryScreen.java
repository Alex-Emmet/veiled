package net.methanium.veiled.client.screen.inventory;

import java.util.Optional;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;

public abstract class PanelInventoryScreen<M extends AbstractContainerMenu> extends HotbarInventoryScreen<M> {
    protected PanelInventoryScreen(M menu, Player player, Component title) { super(menu, player, title); }
    protected abstract GuiEventListener panelInput();
    protected abstract boolean clearPanelDraggingOnRelease();
    private boolean inventoryChrome(double x, double y) {
        return HotbarLayout.containsInventoryChrome(x, y, leftPos, topPos, player.getMainArm());
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (inventoryChrome(event.x(), event.y())) return super.mouseClicked(event, doubleClick);
        var panel = panelInput();
        boolean handled = panel.mouseClicked(event, doubleClick);
        if (handled) { setFocused(panel); setDragging(event.button() == InputConstants.MOUSE_BUTTON_LEFT); }
        return handled;
    }
    @Override public Optional<GuiEventListener> getChildAt(double x, double y) {
        return inventoryChrome(x, y) ? Optional.empty() : super.getChildAt(x, y);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return panelInput().mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (inventoryChrome(event.x(), event.y())) return super.mouseReleased(event);
        if (clearPanelDraggingOnRelease()) setDragging(false);
        return panelInput().mouseReleased(event);
    }
    @Override public boolean mouseScrolled(double x, double y, double h, double v) {
        return panelInput().mouseScrolled(x, y, h, v);
    }
}

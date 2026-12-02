package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.server.item.inventory.*;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.methanium.veiled.server.item.inventory.VeiledInventoryMenu;

public abstract class HotbarInventoryScreen<M extends AbstractContainerMenu> extends AbstractContainerScreen<M> {
    public record ChromeBounds(int x, int y, int top, int left, int right) {}

    public static ChromeBounds chromeBounds(int width, int height, HumanoidArm mainArm) {
        int x = HotbarLayout.x(width);
        return new ChromeBounds(x, HotbarLayout.y(height), HotbarLayout.chromeTop(height),
            x + HotbarLayout.chromeLeft(mainArm), x + HotbarLayout.chromeRight(mainArm));
    }

    protected final Player player;

    private HotbarMenuLayout hotbarLayout;
    private HumanoidArm appliedMainArm;

    protected HotbarInventoryScreen(M menu, Player player, Component title) {
        super(menu, player.getInventory(), title, HotbarLayout.WIDTH, HotbarLayout.HEIGHT);
        this.player = player;
    }

    @Override
    protected final void init() {
        super.init();
        if (hotbarLayout == null) hotbarLayout = new HotbarMenuLayout(menu);
        leftPos = HotbarLayout.x(width);
        topPos = HotbarLayout.y(height);
        appliedMainArm = player.getMainArm();
        hotbarLayout.apply(appliedMainArm);
        initVeiledWidgets();
    }

    protected abstract void initVeiledWidgets();

    @Override
    public final void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        HotbarRenderer.extract(graphics, player, leftPos, topPos);
        extractVeiledBackground(graphics, mouseX, mouseY, partialTick);
    }

    protected void extractVeiledBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {}

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {}

    @Override
    protected boolean hasClickedOutside(double mouseX, double mouseY, int left, int top) {
        if (HotbarLayout.containsInventoryChrome(mouseX, mouseY, left, top, player.getMainArm())) {
            return false;
        }
        return super.hasClickedOutside(mouseX, mouseY, left, top);
    }

    @Override
    protected void slotClicked(Slot slot, int slotId, int buttonNum, ContainerInput input) {
        if (handlePopupClick(slot, slotId, buttonNum, input)) return;
        if (menu instanceof VeiledInventoryMenu veiledMenu && input == ContainerInput.THROW) {
            if (slot == null || !veiledMenu.isAccessibleInventorySlot(slotId)
                    || veiledMenu.isPopupOpen() && slotId == veiledMenu.popupSourceMenuSlot()) return;
            super.slotClicked(slot, slotId, buttonNum, input);
            return;
        }
        if (menu instanceof VeiledInventoryMenu veiledMenu && veiledMenu.isPopupOpen()) {
            if (input == ContainerInput.PICKUP_ALL || input == ContainerInput.QUICK_CRAFT
                    || input == ContainerInput.QUICK_MOVE) return;
            if (input == ContainerInput.SWAP) {
                if (!veiledMenu.isPlayerInventorySlot(slotId)) return;
                int swappedMenuSlot = buttonNum == net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND
                    ? VeiledInventoryMenu.OFFHAND_INDEX
                    : buttonNum >= 0 && buttonNum < 9 ? VeiledInventoryMenu.HOTBAR_START + buttonNum : -1;
                if (swappedMenuSlot < 0) return;
                int source = veiledMenu.popupSourceMenuSlot();
                if (slotId == source || swappedMenuSlot == source) return;
            }
        }
        if (menu instanceof VeiledInventoryMenu veiledMenu && veiledMenu.isPopupOpen()
                && slotId == veiledMenu.popupSourceMenuSlot()) return;
        if (input == ContainerInput.PICKUP_ALL
                && (slot == null || HotbarMenuLayout.hotbarIndex(menu, slotId).isEmpty())) return;
        super.slotClicked(slot, slotId, buttonNum, input);
    }

    protected boolean handlePopupClick(Slot slot, int menuSlot, int mouseButton, ContainerInput input) {
        return false;
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        HumanoidArm currentArm = player.getMainArm();
        if (hotbarLayout != null && currentArm != appliedMainArm) {
            appliedMainArm = currentArm;
            hotbarLayout.apply(currentArm);
        }
    }

    @Override
    public void removed() {
        if (hotbarLayout != null) hotbarLayout.restore();
        super.removed();
    }
}

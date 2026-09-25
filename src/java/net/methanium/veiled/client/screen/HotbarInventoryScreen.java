package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.VeiledInteractionLauncher;
import net.methanium.veiled.client.hotbar.HotbarActionResolver;

abstract class HotbarInventoryScreen extends AbstractContainerScreen<InventoryMenu> {
    protected final Player player;

    private final HotbarMenuLayout hotbarLayout;
    private HumanoidArm appliedMainArm;

    protected HotbarInventoryScreen(Player player, Component title) {
        super(player.inventoryMenu, player.getInventory(), title, HotbarLayout.WIDTH, HotbarLayout.HEIGHT);
        this.player = player;
        this.hotbarLayout = new HotbarMenuLayout(player.inventoryMenu);
    }

    @Override
    protected final void init() {
        super.init();
        leftPos = HotbarLayout.x(width);
        topPos = HotbarLayout.y(height);
        appliedMainArm = player.getMainArm();
        hotbarLayout.apply(appliedMainArm);
        initVeiledWidgets();
    }

    protected abstract void initVeiledWidgets();

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        HotbarRenderer.extract(graphics, player, leftPos, topPos);
    }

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
        if (buttonNum == 0 && slot != null && slotId >= InventoryMenu.USE_ROW_SLOT_START
                && slotId < InventoryMenu.USE_ROW_SLOT_END) {
            int hotbarIndex = slotId - InventoryMenu.USE_ROW_SLOT_START;
            var binding = HotbarActionResolver.resolve(ClientGameState.view()).stream()
                .filter(value -> value.slot() == hotbarIndex).findFirst().orElse(null);
            if (binding != null) {
                VeiledInteractionLauncher.activate(binding.action());
                return;
            }
        }
        if (input == ContainerInput.QUICK_MOVE) {
            return;
        }
        if (input == ContainerInput.PICKUP_ALL
                && (slot == null || slotId < InventoryMenu.USE_ROW_SLOT_START
                    || slotId >= InventoryMenu.USE_ROW_SLOT_END)) {
            return;
        }
        super.slotClicked(slot, slotId, buttonNum, input);
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        HumanoidArm currentArm = player.getMainArm();
        if (currentArm != appliedMainArm) {
            appliedMainArm = currentArm;
            hotbarLayout.apply(currentArm);
        }
    }

    @Override
    public void removed() {
        hotbarLayout.restore();
        super.removed();
    }
}

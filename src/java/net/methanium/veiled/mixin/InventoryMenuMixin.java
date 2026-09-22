package net.methanium.veiled.mixin;

import net.methanium.veiled.server.VeiledInventoryPolicy;
import net.methanium.veiled.inventory.HiddenInventorySlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.InventoryMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InventoryMenu.class)
public abstract class InventoryMenuMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void veiled$hideUpperInventory(Inventory inventory, boolean active,
            net.minecraft.world.entity.player.Player owner, CallbackInfo callback) {
        InventoryMenu menu = (InventoryMenu) (Object) this;
        for (int index = 0; index < menu.slots.size(); index++) {
            var slot = menu.slots.get(index);
            if (slot.container instanceof Inventory
                    && VeiledInventoryPolicy.removedSlot(slot.index)) {
                menu.slots.set(index, new HiddenInventorySlot(slot));
            }
        }
    }
}

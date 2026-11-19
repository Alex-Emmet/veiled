package net.methanium.veiled.mixin.inventory;

import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.item.inventory.VeiledInventoryPolicy;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Inventory.class)
public abstract class InventoryMixin {
    @Inject(method = "setChanged", at = @At("RETURN"))
    private void veiled$observerInventoryChanged(org.spongepowered.asm.mixin.injection.callback.CallbackInfo callback) {
        Inventory inventory = (Inventory) (Object) this;
        if (!(inventory.player instanceof ServerPlayer player) || !player.level().getServer().isSameThread()) return;
        var manager = ServerRuntime.find(player.level().getServer());
        if (manager != null) manager.observerLifecycle().toolkit().markDirty(player.getUUID());
    }
    @Unique
    private boolean veiled$isRestricted() {
        Inventory inventory = (Inventory) (Object) this;
        if (!(inventory.player instanceof ServerPlayer player)) return false;
        GameManager manager = ServerRuntime.find(player.level().getServer());
        return manager != null && manager.worldAccess().inventoryRestricted(player);
    }

    @Inject(method = "getFreeSlot", at = @At("HEAD"), cancellable = true)
    private void veiled$getFreeHotbarSlot(CallbackInfoReturnable<Integer> callback) {
        if (!veiled$isRestricted()) return;
        Inventory inventory = (Inventory) (Object) this;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (!VeiledInventoryPolicy.isHotbarSlot(slot)) continue;
            if (inventory.getItem(slot).isEmpty()) {
                callback.setReturnValue(slot);
                return;
            }
        }
        callback.setReturnValue(-1);
    }

    @Inject(method = "getSlotWithRemainingSpace", at = @At("HEAD"), cancellable = true)
    private void veiled$getHotbarStack(ItemStack stack, CallbackInfoReturnable<Integer> callback) {
        if (!veiled$isRestricted()) return;
        Inventory inventory = (Inventory) (Object) this;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (!VeiledInventoryPolicy.isHotbarSlot(slot)) continue;
            ItemStack current = inventory.getItem(slot);
            if (!current.isEmpty() && ItemStack.isSameItemSameComponents(current, stack)
                    && current.getCount() < current.getMaxStackSize()) {
                callback.setReturnValue(slot);
                return;
            }
        }
        callback.setReturnValue(-1);
    }
}

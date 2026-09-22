package net.methanium.veiled.mixin;

import net.methanium.veiled.server.VeiledInventoryPolicy;
import net.minecraft.core.NonNullList;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Inventory.class)
public abstract class InventoryMixin {
    @Inject(method = "getFreeSlot", at = @At("HEAD"), cancellable = true)
    private void veiled$getFreeHotbarSlot(CallbackInfoReturnable<Integer> callback) {
        Inventory inventory = (Inventory) (Object) this;
        NonNullList<ItemStack> items = inventory.getNonEquipmentItems();
        for (int slot = VeiledInventoryPolicy.HOTBAR_START;
                slot < VeiledInventoryPolicy.HOTBAR_END; slot++) {
            if (items.get(slot).isEmpty()) {
                callback.setReturnValue(slot);
                return;
            }
        }
        callback.setReturnValue(-1);
    }

    @Inject(method = "getSlotWithRemainingSpace", at = @At("HEAD"), cancellable = true)
    private void veiled$getHotbarStack(ItemStack stack, CallbackInfoReturnable<Integer> callback) {
        Inventory inventory = (Inventory) (Object) this;
        for (int slot = VeiledInventoryPolicy.HOTBAR_START;
                slot < VeiledInventoryPolicy.HOTBAR_END; slot++) {
            ItemStack current = inventory.getNonEquipmentItems().get(slot);
            if (!current.isEmpty()
                    && ItemStack.isSameItemSameComponents(current, stack)
                    && current.getCount() < current.getItem().getDefaultMaxStackSize()) {
                callback.setReturnValue(slot);
                return;
            }
        }
        callback.setReturnValue(-1);
    }

    @Inject(method = "setItem", at = @At("HEAD"), cancellable = true)
    private void veiled$rejectUpperInventory(int slot, ItemStack stack, CallbackInfo callback) {
        if (VeiledInventoryPolicy.removedSlot(slot) && !stack.isEmpty()) {
            callback.cancel();
        }
    }

    @Inject(method = "getItem", at = @At("HEAD"), cancellable = true)
    private void veiled$hideUpperInventory(int slot, CallbackInfoReturnable<ItemStack> callback) {
        if (VeiledInventoryPolicy.removedSlot(slot)) {
            callback.setReturnValue(ItemStack.EMPTY);
        }
    }

    @Inject(method = "load", at = @At("TAIL"))
    private void veiled$clearLoadedUpperInventory(ValueInput.TypedInputList<ItemStackWithSlot> input,
            CallbackInfo callback) {
        VeiledInventoryPolicy.clearUpperInventory((Inventory) (Object) this);
    }

    @Inject(method = "replaceWith", at = @At("TAIL"))
    private void veiled$clearReplacedUpperInventory(Inventory other, CallbackInfo callback) {
        VeiledInventoryPolicy.clearUpperInventory((Inventory) (Object) this);
    }
}

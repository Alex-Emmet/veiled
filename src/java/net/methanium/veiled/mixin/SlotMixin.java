package net.methanium.veiled.mixin;

import net.methanium.veiled.server.VeiledInventoryPolicy;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Slot.class)
public abstract class SlotMixin {
    @Inject(method = "mayPlace", at = @At("HEAD"), cancellable = true)
    private void veiled$rejectUpperPlacement(ItemStack stack, CallbackInfoReturnable<Boolean> callback) {
        Slot slot = (Slot) (Object) this;
        if (slot.container instanceof Inventory
                && VeiledInventoryPolicy.removedSlot(slot.index)) {
            callback.setReturnValue(false);
        }
    }

    @Inject(method = "mayPickup", at = @At("HEAD"), cancellable = true)
    private void veiled$rejectUpperPickup(net.minecraft.world.entity.player.Player player,
            CallbackInfoReturnable<Boolean> callback) {
        Slot slot = (Slot) (Object) this;
        if (slot.container instanceof Inventory
                && VeiledInventoryPolicy.removedSlot(slot.index)) {
            callback.setReturnValue(false);
        }
    }
}

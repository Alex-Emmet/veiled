package net.methanium.veiled.mixin.inventory;

import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.item.inventory.VeiledInventoryPolicy;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Slot.class)
public abstract class SlotMixin {
    @Unique
    private boolean veiled$isRestrictedInventorySlot() {
        Slot slot = (Slot) (Object) this;
        if (!(slot.container instanceof Inventory inventory)
                || !VeiledInventoryPolicy.removedSlot(slot.getContainerSlot())
                || !(inventory.player instanceof ServerPlayer player)) return false;
        GameManager manager = ServerRuntime.find(player.level().getServer());
        return manager != null && manager.worldAccess().inventoryRestricted(player);
    }

    @Inject(method = "mayPlace", at = @At("HEAD"), cancellable = true)
    private void veiled$rejectUpperPlacement(ItemStack stack, CallbackInfoReturnable<Boolean> callback) {
        if (veiled$isRestrictedInventorySlot()) callback.setReturnValue(false);
    }

    @Inject(method = "mayPickup", at = @At("HEAD"), cancellable = true)
    private void veiled$rejectUpperPickup(net.minecraft.world.entity.player.Player player,
            CallbackInfoReturnable<Boolean> callback) {
        if (veiled$isRestrictedInventorySlot()) callback.setReturnValue(false);
    }
}

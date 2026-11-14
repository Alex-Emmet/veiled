package net.methanium.veiled.gametest.mixin;

import net.methanium.veiled.server.InventoryProbe;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Inventory.class)
abstract class InventoryMutationProbe {
    @Inject(method = "setItem", at = @At("HEAD"))
    private void veiledGametest$countMutation(int slot, ItemStack stack, CallbackInfo ci) {
        InventoryProbe.mutation((Inventory) (Object) this);
    }
}

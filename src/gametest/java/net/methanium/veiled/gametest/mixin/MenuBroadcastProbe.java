package net.methanium.veiled.gametest.mixin;

import net.methanium.veiled.server.InventoryProbe;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractContainerMenu.class)
abstract class MenuBroadcastProbe {
    @Inject(method = "broadcastChanges", at = @At("HEAD"))
    private void veiledGametest$countBroadcast(CallbackInfo ci) {
        InventoryProbe.broadcast((AbstractContainerMenu) (Object) this);
    }
}

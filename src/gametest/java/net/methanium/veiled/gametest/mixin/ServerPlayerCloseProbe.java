package net.methanium.veiled.gametest.mixin;

import net.methanium.veiled.server.InventoryProbe;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class ServerPlayerCloseProbe {
    @Inject(method = "closeContainer", at = @At("HEAD"))
    private void veiledGametest$countClose(CallbackInfo ci) {
        InventoryProbe.close((ServerPlayer) (Object) this);
        net.methanium.veiled.server.ManagedInventorySweepProbe.closing((ServerPlayer) (Object) this);
    }
}

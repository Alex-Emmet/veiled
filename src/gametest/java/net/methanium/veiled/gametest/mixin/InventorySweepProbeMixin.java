package net.methanium.veiled.gametest.mixin;

import net.methanium.veiled.server.ManagedInventorySweepProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.methanium.veiled.server.PlayerConnectionCoordinator")
abstract class InventorySweepProbeMixin {
    @Inject(method = "enforceInventories", at = @At("TAIL"))
    private void veiledGametest$sweepCompleted(CallbackInfo ci) {
        ManagedInventorySweepProbe.completed(this);
    }
}

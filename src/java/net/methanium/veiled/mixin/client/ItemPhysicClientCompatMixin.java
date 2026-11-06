package net.methanium.veiled.mixin.client;

import net.methanium.veiled.client.item.ClientMatchItemControls;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "team.creative.itemphysic.client.ItemPhysicClient", remap = false)
public abstract class ItemPhysicClientCompatMixin {
    @Shadow(remap = false) public static int throwCharge;

    @Inject(method = "gameTick", at = @At("HEAD"), cancellable = true, remap = false)
    private static void veiled$useOwnThrowing(CallbackInfo ci) {
        if (!ClientMatchItemControls.active()) return;
        throwCharge = 0;
        ci.cancel();
    }

    @Inject(method = "onPlayerInteract", at = @At("HEAD"), cancellable = true, remap = false)
    private static void veiled$disableExternalRightClickPickup(Player player, CallbackInfoReturnable<Boolean> cir) {
        if (ClientMatchItemControls.active()) cir.setReturnValue(false);
    }

    @Inject(method = "onPlayerInteractClient", at = @At("HEAD"), cancellable = true, remap = false)
    private static void veiled$disableExternalPickupRequest(Level level, Player player, boolean rightClick,
            CallbackInfoReturnable<Boolean> cir) {
        if (ClientMatchItemControls.active()) cir.setReturnValue(false);
    }
}

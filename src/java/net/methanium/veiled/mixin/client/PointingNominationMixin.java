package net.methanium.veiled.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.methanium.veiled.client.PointingNomination;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public abstract class PointingNominationMixin {
    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void veiled$nominatePointedPlayer(CallbackInfoReturnable<Boolean> callback) {
        Minecraft client = (Minecraft) (Object) this;
        if (net.methanium.veiled.client.CameraViewfinderState.isCameraUseActive(client)) {
            net.methanium.veiled.client.CameraViewfinderState.shutter(client);
            callback.setReturnValue(false);
            return;
        }
        if (PointingNomination.interceptAttack((Minecraft) (Object) this)) callback.setReturnValue(false);
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void veiled$preventPointingAttack(boolean attacking, CallbackInfo callback) {
        Minecraft client = (Minecraft) (Object) this;
        if (net.methanium.veiled.client.CameraViewfinderState.isCameraUseActive(client)
                || PointingNomination.suppressAttack(client)) callback.cancel();
    }

    @Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true)
    private void veiled$highlightPointedPlayer(Entity entity, CallbackInfoReturnable<Boolean> callback) {
        if (PointingNomination.highlighted(entity)) callback.setReturnValue(true);
    }
}

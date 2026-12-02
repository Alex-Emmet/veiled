package net.methanium.veiled.mixin.client.photography;

import net.methanium.veiled.client.photography.*;

import net.methanium.veiled.client.photography.SpyglassZoomState;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Camera.class)
public abstract class SpyglassCameraMixin {
    @Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
    private void veiled$applyZoom(float partialTick, CallbackInfoReturnable<Float> ci) {
        var client = Minecraft.getInstance();
        if (((Camera) (Object) this).entity() == client.player)
            ci.setReturnValue(net.methanium.veiled.client.photography.CameraViewfinderState.isAiming()
                ? net.methanium.veiled.client.photography.CameraViewfinderState.adjustFov(ci.getReturnValueF())
                : SpyglassZoomState.adjustFov(client, ci.getReturnValueF()));
    }
}

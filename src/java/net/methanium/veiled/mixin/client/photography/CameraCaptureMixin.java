package net.methanium.veiled.mixin.client.photography;

import net.methanium.veiled.client.photography.*;

import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class CameraCaptureMixin {
    @Inject(method = "renderItemInHand", at = @At("HEAD"))
    private void veiled$captureCompletedWorld(CallbackInfo callback) {
        net.methanium.veiled.client.photography.ClientPhotographCapture.capturePendingFrame();
    }
}

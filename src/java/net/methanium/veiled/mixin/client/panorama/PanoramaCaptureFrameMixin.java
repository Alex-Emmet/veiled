package net.methanium.veiled.mixin.client.panorama;

import net.minecraft.client.renderer.GameRenderer;
import net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class PanoramaCaptureFrameMixin {
    @Inject(method="render",at=@At("TAIL"))
    private void veiled$captureFrame(CallbackInfo ci) { MinecraftPanoramaCapture.frame(); }
}

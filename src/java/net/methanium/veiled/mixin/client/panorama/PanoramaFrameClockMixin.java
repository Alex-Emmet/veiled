package net.methanium.veiled.mixin.client.panorama;

import net.methanium.veiled.client.panorama.*;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class PanoramaFrameClockMixin {
    @Inject(method = "runTick(Z)V", at = @At("HEAD"))
    private void veiled$beginPanoramaFrame(boolean advanceGameTime, CallbackInfo ci) {
        ClientPanoramaPresentation.advanceFrame((Minecraft)(Object)this, PanoramaFrameClock.begin(System.nanoTime()));
    }
}

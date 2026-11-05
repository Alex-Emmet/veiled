package net.methanium.veiled.mixin.client;

import net.methanium.veiled.client.SpyglassZoomState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class SpyglassScrollMixin {
    @Shadow @Final private Minecraft minecraft;
    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void veiled$scrollZoom(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (window != minecraft.getWindow().handle()) return;
        if (net.methanium.veiled.client.CameraViewfinderState.isAiming()) {
            net.methanium.veiled.client.CameraViewfinderState.scroll(vertical);
            ci.cancel();
        } else if (SpyglassZoomState.scroll(minecraft, vertical)) ci.cancel();
    }
}

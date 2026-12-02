package net.methanium.veiled.mixin.client.panorama;

import net.minecraft.client.Camera;
import net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class PanoramaCameraMixin {
    @Shadow protected abstract void setRotation(float yaw,float pitch);
    @Shadow protected abstract void setPosition(double x,double y,double z);
    @Inject(method="alignWithEntity",at=@At("TAIL"))
    private void veiled$captureCamera(float partialTick,CallbackInfo ci) {
        var view=MinecraftPanoramaCapture.view();if(view==null)return;
        setRotation(view.yaw(),view.pitch());setPosition(view.origin().x(),view.origin().y(),view.origin().z());
    }
}

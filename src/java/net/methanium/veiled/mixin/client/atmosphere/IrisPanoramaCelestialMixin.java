package net.methanium.veiled.mixin.client.atmosphere;

import net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CelestialUniforms", remap = false)
abstract class IrisPanoramaCelestialMixin {
    @Inject(method = "getSunAngle", at = @At("HEAD"), cancellable = true)
    private static void veiled$freezeCelestialAngle(boolean sun, CallbackInfoReturnable<Float> callback) {
        var atmosphere = MinecraftPanoramaCapture.atmosphere();
        if (atmosphere == null) return;
        float angle = (sun ? atmosphere.sunAngle() : atmosphere.moonAngle()) + 90;
        callback.setReturnValue(angle < 0 ? angle + 360 : angle > 360 ? angle - 360 : angle);
    }
}

package net.methanium.veiled.mixin.client.atmosphere;

import net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CapturedRenderingState", remap = false)
abstract class IrisPanoramaFogMixin {
    @Inject(method = "getFogColor", at = @At("HEAD"), cancellable = true)
    private void veiled$freezeFogColor(CallbackInfoReturnable<Vector3d> callback) {
        var atmosphere = MinecraftPanoramaCapture.atmosphere();
        if (atmosphere != null) {
            var color = atmosphere.fog();
            callback.setReturnValue(new Vector3d(color.x, color.y, color.z));
        }
    }
}

package net.methanium.veiled.gametest.mixin;

import net.methanium.veiled.client.atmosphere.ShaderLocalShadowClientGameTest;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(targets = "net.methanium.veiled.client.atmosphere.scene.OpticalTerrainUploads", remap = false)
abstract class OpticalTerrainUploadProbe {
    @ModifyArg(method = "upload", at = @At(value = "INVOKE", ordinal = 1,
        target = "Lnet/methanium/veiled/client/atmosphere/scene/SceneCaptureBudget;reserveTransfer(J)Z"))
    private long veiledGametest$deferPositiveTiles(long bytes) {
        return ShaderLocalShadowClientGameTest.deferPositiveTiles ? Long.MAX_VALUE : bytes;
    }
}

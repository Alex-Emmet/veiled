package net.methanium.veiled.mixin.client.temporal;

import net.irisshaders.iris.gl.IrisRenderSystem;
import org.lwjgl.opengl.GL42C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.shadows.ShadowRenderer", remap = false)
abstract class IrisShadowCaptureMixin {
    @Inject(method = "renderShadows", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/shadows/ShadowCompositeRenderer;renderAll()V"))
    private void veiled$publishShadowWrites(CallbackInfo callback) {
        var pack = net.irisshaders.iris.Iris.getCurrentPack().orElse(null);
        if (pack != null && pack.hasFeature(net.irisshaders.iris.features.FeatureFlags.CUSTOM_IMAGES)
                && pack.getIrisCustomImages().stream().anyMatch(image ->
                    image.name().equals("veiledMaterialA") || image.name().equals("veiledCelestialLayers"))) {
            IrisRenderSystem.memoryBarrier(GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42C.GL_TEXTURE_FETCH_BARRIER_BIT);
        }
    }
}

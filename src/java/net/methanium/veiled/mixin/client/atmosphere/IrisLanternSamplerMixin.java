package net.methanium.veiled.mixin.client.atmosphere;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.gl.texture.TextureAccess;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.samplers.IrisSamplers", remap = false)
abstract class IrisLanternSamplerMixin {
    @Inject(method = "addCustomTextures", at = @At("TAIL"))
    private static void veiled$attachLanternSources(SamplerHolder samplers,
            Object2ObjectMap<String, TextureAccess> textures, CallbackInfo callback) {
        if (samplers.hasSampler("veiledLanternSourcesTex")) {
            samplers.addDynamicSampler(IrisOpticalScene::lanternTexture, null, "veiledLanternSourcesTex");
        }
    }
}

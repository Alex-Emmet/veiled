package net.methanium.veiled.mixin.client.atmosphere;

import com.google.common.collect.ImmutableSet;
import java.util.Set;
import java.util.function.Supplier;
import net.irisshaders.iris.gl.image.GlImage;
import net.irisshaders.iris.gl.image.ImageHolder;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.methanium.veiled.client.atmosphere.VeiledPackIdentity;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
abstract class IrisOpticalSceneMixin {
    @Shadow @Final private ShaderPack pack;
    @Shadow @Final private Set<GlImage> customImages;
    @Unique private boolean veiled$initialized;
    @Unique private boolean veiled$usesActorSamplers;
    @Unique private IrisOpticalScene veiled$scene;

    @Inject(method = "addGbufferOrShadowSamplers", at = @At("RETURN"))
    private void veiled$attachActorSamplers(SamplerHolder samplers, ImageHolder images,
            Supplier<ImmutableSet<Integer>> flipped, boolean fullscreen, boolean shadow, boolean hasTerrain,
            boolean hasLightmap, CallbackInfo callback) {
        if (samplers.hasSampler("veiledSceneActorMeshTex")) {
            veiled$usesActorSamplers = true;
            samplers.addDynamicSampler(() -> veiled$scene == null ? 0 : veiled$scene.actorMeshTexture(),
                null, "veiledSceneActorMeshTex");
        }
        if (samplers.hasSampler("veiledSceneActorAtlasTex")) {
            samplers.addDynamicSampler(() -> veiled$scene == null ? 0 : veiled$scene.actorAtlasTexture(),
                null, "veiledSceneActorAtlasTex");
        }
    }

    @Inject(method = "beginLevelRendering", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/uniforms/FrameUpdateNotifier;onNewFrame()V"))
    private void veiled$publishOpticalScene(CallbackInfo callback) {
        if (!veiled$initialized) {
            veiled$initialized = true;
            var options = pack.getShaderPackOptions();
            if (VeiledPackIdentity.inspect(options.getIncludes()) == VeiledPackIdentity.HOST
                    && options.getOptionSet().isBooleanOption("VEILED_DIRECT_BLOCK_LIGHTS")
                    && options.getOptionValues().getBooleanValueOrDefault("VEILED_DIRECT_BLOCK_LIGHTS")) {
                veiled$scene = new IrisOpticalScene(customImages,
                    Integer.parseInt(options.getOptionValues().getStringValueOrDefault("LPV_SIZE")), veiled$usesActorSamplers);
            }
        }
        if (veiled$scene != null) veiled$scene.publish();
    }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void veiled$dropOpticalScene(CallbackInfo callback) {
        if (veiled$scene != null) veiled$scene.close();
        veiled$scene = null;
    }
}

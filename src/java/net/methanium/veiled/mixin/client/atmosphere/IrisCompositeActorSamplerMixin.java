package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.gl.texture.TextureAccess;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.methanium.veiled.client.atmosphere.IrisActorSamplerAccess;
import net.methanium.veiled.client.atmosphere.reflection.IrisControlSamplerAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.CompositeRenderer", remap = false)
abstract class IrisCompositeActorSamplerMixin {
    @Shadow @Final private WorldRenderingPipeline pipeline;

    @WrapOperation(method = "createProgram", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/samplers/IrisSamplers;addCustomTextures(Lnet/irisshaders/iris/gl/sampler/SamplerHolder;Lit/unimi/dsi/fastutil/objects/Object2ObjectMap;)V"))
    private void veiled$attachActorSamplers(SamplerHolder samplers, Object2ObjectMap<String, TextureAccess> textures,
            Operation<Void> addCustomTextures) {
        addCustomTextures.call(samplers, textures);
        if (pipeline instanceof IrisActorSamplerAccess access) access.veiled$attachActorSamplers(samplers);
    }

    @WrapOperation(method = "createComputes", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/samplers/IrisSamplers;addCustomTextures(Lnet/irisshaders/iris/gl/sampler/SamplerHolder;Lit/unimi/dsi/fastutil/objects/Object2ObjectMap;)V"))
    private void veiled$attachControlSampler(SamplerHolder samplers, Object2ObjectMap<String, TextureAccess> textures,
            Operation<Void> addCustomTextures) {
        addCustomTextures.call(samplers, textures);
        if (pipeline instanceof IrisControlSamplerAccess access) access.veiled$attachControlSampler(samplers);
    }
}

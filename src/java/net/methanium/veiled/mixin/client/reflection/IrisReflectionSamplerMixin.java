package net.methanium.veiled.mixin.client.reflection;

import com.google.common.collect.ImmutableSet;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import java.util.function.Supplier;
import net.irisshaders.iris.gl.image.ImageHolder;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.methanium.veiled.client.atmosphere.reflection.IrisControlSamplerAccess;
import net.methanium.veiled.client.atmosphere.reflection.ReflectionControlAtlas;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
abstract class IrisReflectionSamplerMixin implements IrisControlSamplerAccess {
    @Shadow public abstract AbstractTexture getWhitePixel();
    @Unique private boolean veiled$usesControls;

    @Inject(method = "addGbufferOrShadowSamplers", at = @At("RETURN"))
    private void veiled$attachControlSampler(SamplerHolder samplers, ImageHolder images,
            Supplier<ImmutableSet<Integer>> flipped, boolean fullscreen, boolean shadow, boolean hasTerrain,
            boolean hasLightmap, CallbackInfo callback) {
        veiled$attachControlSampler(samplers);
    }

    @Override
    public void veiled$attachControlSampler(SamplerHolder samplers) {
        if (!samplers.hasSampler("veiledSurfaceControls")) return;

        veiled$usesControls = true;
        samplers.addDynamicSampler(() -> {
            int controls = ReflectionControlAtlas.textureId();
            return controls == 0 ? ((GlTexture) getWhitePixel().getTexture()).glId() : controls;
        }, null, "veiledSurfaceControls");
    }

    @Inject(method = "beginLevelRendering", at = @At("HEAD"))
    private void veiled$uploadControlSprites(CallbackInfo callback) {
        if (veiled$usesControls) ReflectionControlAtlas.uploadIfNeeded();
    }

    @Inject(method = "onSetAlbedoTex", at = @At("TAIL"))
    private void veiled$trackAlbedoAtlas(GpuTextureView view, CallbackInfo callback) {
        if (veiled$usesControls) ReflectionControlAtlas.bindAlbedo(view == null ? null : view.texture());
    }
}

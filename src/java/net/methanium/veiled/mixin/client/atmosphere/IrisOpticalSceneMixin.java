package net.methanium.veiled.mixin.client.atmosphere;

import com.google.common.collect.ImmutableSet;
import com.mojang.logging.LogUtils;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.Set;
import java.util.function.Supplier;
import net.irisshaders.iris.gl.image.GlImage;
import net.irisshaders.iris.gl.image.ImageHolder;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.mixin.LevelRendererAccessor;
import net.irisshaders.iris.pipeline.CompositeRenderer;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.irisshaders.iris.targets.RenderTargets;
import net.methanium.veiled.client.atmosphere.IrisActorSamplerAccess;
import net.methanium.veiled.client.atmosphere.IrisGpuTimingAccess;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.ShaderGpuTimings;
import net.methanium.veiled.client.atmosphere.VeiledPackIdentity;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL45C;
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
abstract class IrisOpticalSceneMixin implements IrisGpuTimingAccess, IrisActorSamplerAccess {
    @Shadow @Final private ShaderPack pack;
    @Shadow @Final private Set<GlImage> customImages;
    @Shadow @Final private RenderTargets renderTargets;
    @Shadow @Final private CompositeRenderer beginRenderer;
    @Shadow @Final private CompositeRenderer prepareRenderer;
    @Shadow @Final private CompositeRenderer deferredRenderer;
    @Unique private boolean veiled$initialized;
    @Unique private boolean veiled$usesActorSamplers;
    @Unique private IrisOpticalScene veiled$scene;
    @Unique private ShaderGpuTimings veiled$timings;

    @Inject(method = "addGbufferOrShadowSamplers", at = @At("RETURN"))
    private void veiled$attachTerrainActorSamplers(SamplerHolder samplers, ImageHolder images,
            Supplier<ImmutableSet<Integer>> flipped, boolean fullscreen, boolean shadow, boolean hasTerrain,
            boolean hasLightmap, CallbackInfo callback) {
        veiled$attachActorSamplers(samplers);
    }

    @Override
    public void veiled$attachActorSamplers(SamplerHolder samplers) {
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
            var effective = options.getOptionValues();
            boolean host = VeiledPackIdentity.inspect(options.getIncludes()) == VeiledPackIdentity.HOST;
            if (host) {
                veiled$timings = ShaderGpuTimings.create();
                if (veiled$timings != null && GL.getCapabilities().OpenGL45) veiled$reportLogicalStorage();
            }
            if (host && options.getOptionSet().isBooleanOption("VEILED_DIRECT_BLOCK_LIGHTS")
                    && effective.getBooleanValueOrDefault("VEILED_DIRECT_BLOCK_LIGHTS")) {
                boolean actors = veiled$usesActorSamplers
                    && (effective.getBooleanValueOrDefault("VEILED_ACTOR_SHADOWS")
                        || effective.getBooleanValueOrDefault("VEILED_REFLECTIONS"));
                veiled$scene = new IrisOpticalScene(customImages,
                    Integer.parseInt(effective.getStringValueOrDefault("LPV_SIZE")), actors);
            }
        }
        if (veiled$scene != null) {
            var capture = veiled$timings == null ? null : veiled$timings.beginCapture();
            veiled$scene.publish(capture);
            if (capture != null) veiled$scene.recordTimings(veiled$timings);
        }
    }

    @Unique
    private void veiled$reportLogicalStorage() {
        long bytes = 0;
        for (var image : customImages) {
            if (!image.getName().startsWith("veiled")) continue;
            int id = image.getId();
            bytes = Math.addExact(bytes, veiled$logicalTextureBytes(image.getName(), image.getInternalFormat().name(),
                GL45C.glGetTextureLevelParameteri(id, 0, GL45C.GL_TEXTURE_WIDTH),
                GL45C.glGetTextureLevelParameteri(id, 0, GL45C.GL_TEXTURE_HEIGHT),
                GL45C.glGetTextureLevelParameteri(id, 0, GL45C.GL_TEXTURE_DEPTH)));
        }
        for (int slot = 0; slot < renderTargets.getRenderTargetCount(); slot++) {
            var target = renderTargets.get(slot);
            if (target == null) continue;
            bytes = Math.addExact(bytes, veiled$logicalTextureBytes("colortex" + slot, target.getInternalFormat().name(),
                target.getWidth(), target.getHeight(), 1));
        }
        LogUtils.getLogger().info("Veiled logical bytes for known Iris images and one copy per framebuffer slot {}. "
            + "Extra backing copies, host textures and driver memory are excluded.", bytes);
    }

    @Unique
    private static long veiled$logicalTextureBytes(String name, String format, int width, int height, int depth) {
        int bytesPerTexel = RendererContract.storageBytesPerTexel(format);
        if (bytesPerTexel == 0 || width <= 0 || height <= 0 || depth <= 0) {
            LogUtils.getLogger().info("Veiled logical storage {} {} {}x{}x{} bytes unknown", name, format, width, height, depth);
            return 0;
        }
        long bytes = Math.multiplyExact(Math.multiplyExact((long) width * height, depth), bytesPerTexel);
        LogUtils.getLogger().info("Veiled logical storage {} {} {}x{}x{} bytes {}", name, format, width, height, depth, bytes);
        return bytes;
    }

    @WrapOperation(method = {"beginLevelRendering", "renderShadows", "beginTranslucents", "finalizeLevelRendering"},
        at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/pipeline/CompositeRenderer;renderAll()V"))
    private void veiled$timeComposite(CompositeRenderer renderer, Operation<Void> render) {
        if (veiled$timings == null) {
            render.call(renderer);
            return;
        }

        String stage = renderer == beginRenderer ? "begin" : renderer == prepareRenderer ? "prepare"
            : renderer == deferredRenderer ? "deferred" : "composite";
        veiled$timings.measure(stage, () -> render.call(renderer));
    }

    @WrapOperation(method = "renderShadows", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/shadows/ShadowRenderer;renderShadows(Lnet/irisshaders/iris/mixin/LevelRendererAccessor;Lnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V"))
    private void veiled$timeShadows(ShadowRenderer renderer, LevelRendererAccessor levelRenderer, Camera camera,
            CameraRenderState state, Operation<Void> render) {
        if (veiled$timings == null) render.call(renderer, levelRenderer, camera, state);
        else veiled$timings.measure("shadows", () -> render.call(renderer, levelRenderer, camera, state));
    }

    @Override
    public ShaderGpuTimings veiled$gpuTimings() {
        return veiled$timings;
    }

    @Inject(method = "renderShadows", at = @At("RETURN"))
    private void veiled$beginOpaqueSpan(CallbackInfo ci) {
        if (veiled$timings != null) veiled$timings.beginDetail("opaque geometry");
    }

    @Inject(method = {"beginTranslucents", "finalizeLevelRendering"}, at = @At("HEAD"))
    private void veiled$finishGeometrySpan(CallbackInfo ci) {
        if (veiled$timings != null) veiled$timings.endDetail();
    }

    @Inject(method = "beginTranslucents", at = @At("RETURN"))
    private void veiled$beginForwardSpan(CallbackInfo ci) {
        if (veiled$timings != null) veiled$timings.beginDetail("forward geometry");
    }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void veiled$dropOpticalScene(CallbackInfo callback) {
        if (veiled$scene != null) veiled$scene.close();
        veiled$scene = null;
        if (veiled$timings != null) veiled$timings.close();
        veiled$timings = null;
    }
}

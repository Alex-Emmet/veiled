package net.methanium.veiled.mixin.client.atmosphere;

import com.google.common.collect.ImmutableSet;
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
import net.irisshaders.iris.shaderpack.properties.PackDirectives;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.irisshaders.iris.targets.RenderTargets;
import net.methanium.veiled.client.atmosphere.IrisActorSamplerAccess;
import net.methanium.veiled.client.atmosphere.IrisGpuTimingAccess;
import net.methanium.veiled.client.atmosphere.ShaderGpuTimings;
import net.methanium.veiled.client.atmosphere.VeiledPackIdentity;
import net.methanium.veiled.client.atmosphere.RendererReloadDiagnostics;
import net.methanium.veiled.client.atmosphere.RendererAllocationLedger;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.lwjgl.opengl.GL;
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
    @Shadow @Final private PackDirectives packDirectives;
    @Shadow @Final private RenderTargets renderTargets;
    @Shadow @Final private Set<GlImage> customImages;
    @Shadow @Final private CompositeRenderer beginRenderer;
    @Shadow @Final private CompositeRenderer prepareRenderer;
    @Shadow @Final private CompositeRenderer deferredRenderer;
    @Unique private boolean veiled$initialized;
    @Unique private boolean veiled$usesActorSamplers;
    @Unique private IrisOpticalScene veiled$scene;
    @Unique private ShaderGpuTimings veiled$timings;
    @Unique private int veiled$ledgerWidth, veiled$ledgerHeight;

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
            }
            if (host && options.getOptionSet().isBooleanOption("VEILED_DIRECT_BLOCK_LIGHTS")
                    && effective.getBooleanValueOrDefault("VEILED_DIRECT_BLOCK_LIGHTS")) {
                boolean actors = veiled$usesActorSamplers
                    && (effective.getBooleanValueOrDefault("VEILED_ACTOR_SHADOWS")
                        || effective.getBooleanValueOrDefault("VEILED_REFLECTIONS"));
                try (var stage = RendererReloadDiagnostics.rendererWork("initialize_optical_scene")) {
                    veiled$scene = new IrisOpticalScene(customImages,
                        Integer.parseInt(effective.getStringValueOrDefault("LPV_SIZE")), actors);
                    stage.complete();
                }
            }
        }
        int width = renderTargets.getCurrentWidth(), height = renderTargets.getCurrentHeight();
        if (veiled$timings != null && GL.getCapabilities().OpenGL45
                && (width != veiled$ledgerWidth || height != veiled$ledgerHeight)) {
            veiled$ledgerWidth = width;
            veiled$ledgerHeight = height;
            RendererAllocationLedger.capture(veiled$timings.pipeline(), renderTargets, packDirectives, customImages);
        }
        if (veiled$scene != null) {
            var capture = veiled$timings == null ? null : veiled$timings.beginCapture();
            long start = capture == null ? 0 : System.nanoTime();
            veiled$scene.publish(capture);
            if (capture != null) {
                var target = net.minecraft.client.Minecraft.getInstance().gameRenderer.mainRenderTarget();
                veiled$timings.recordCpu("optical scene " + target.width + "x" + target.height + " "
                    + veiled$scene.captureStatus(), System.nanoTime() - start);
                veiled$scene.recordTimings(veiled$timings);
            }
        }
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

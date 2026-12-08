package net.methanium.veiled.mixin.client.temporal;

import com.google.common.collect.ImmutableSet;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.irisshaders.iris.features.FeatureFlags;
import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;
import net.irisshaders.iris.gl.image.ImageHolder;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.gl.texture.InternalTextureFormat;
import net.irisshaders.iris.gui.option.IrisVideoSettings;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.properties.PackShadowDirectives;
import net.irisshaders.iris.shaderpack.properties.ShadowCullState;
import net.irisshaders.iris.targets.RenderTarget;
import net.irisshaders.iris.targets.RenderTargets;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.methanium.veiled.client.atmosphere.IrisShaderOptionsAccess;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.ShaderRuntimeDiagnostics;
import net.methanium.veiled.client.atmosphere.VeiledPackIdentity;
import net.methanium.veiled.client.atmosphere.scene.ClientRenderView;
import net.methanium.veiled.client.atmosphere.temporal.ActorTemporalFrame;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import net.methanium.veiled.client.atmosphere.temporal.GuidanceTemporalUniform;
import net.methanium.veiled.client.atmosphere.temporal.IrisTemporalTargets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.AbstractTexture;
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
abstract class IrisTemporalPipelineMixin implements IrisTemporalTargets {
    @Shadow @Final private ShaderPack pack;
    @Shadow @Final private RenderTargets renderTargets;
    @Shadow @Final private PackShadowDirectives shadowDirectives;
    @Shadow public abstract AbstractTexture getWhitePixel();
    @Unique private static long veiled$nextPipelineSerial;
    @Unique private long veiled$pipelineSerial;
    @Unique private boolean veiled$hostPack;
    @Unique private Map<String, String> veiled$effectiveOptions;
    @Unique private ShaderRuntimeDiagnostics veiled$diagnostics = ShaderRuntimeDiagnostics.INVALID;
    @Unique private WeakReference<ClientLevel> veiled$diagnosticWorld = new WeakReference<>(null);
    @Unique private Boolean veiled$requestsTaa;
    @Unique private boolean veiled$usesLpv;
    @Unique private boolean veiled$reflectionDenoise;
    @Unique private boolean veiled$directHistory;
    @Unique private boolean veiled$reportedReflectionTargetFailure;
    @Unique private int veiled$fogVolumeWidth;
    @Unique private int veiled$fogVolumeHeight;
    @Unique private boolean veiled$reportedFogVolumeTargetFailure;
    @Unique private boolean veiled$reportedTaaTargetFailure;
    @Unique private GlFramebuffer veiled$mask;
    @Unique private GpuTexture veiled$maskDepth;
    @Unique private int veiled$maskTexture;
    @Unique private int veiled$maskWidth;
    @Unique private int veiled$maskHeight;
    @Unique private ActorTemporalFrame veiled$actorMotion;

    @Inject(method = "addGbufferOrShadowSamplers", at = @At("RETURN"))
    private void veiled$attachActorMotion(SamplerHolder samplers, ImageHolder images,
            Supplier<ImmutableSet<Integer>> flipped, boolean fullscreen, boolean shadow, boolean hasTerrain,
            boolean hasLightmap, CallbackInfo callback) {
        if (!samplers.hasSampler("veiledActorMotion")) return;

        if (veiled$actorMotion == null) veiled$actorMotion = new ActorTemporalFrame();
        samplers.addDynamicSampler(() -> {
            int texture = veiled$actorMotion.textureId();
            return texture != 0 ? texture : ((GlTexture) getWhitePixel().getTexture()).glId();
        }, null, "veiledActorMotion");
    }

    @Override
    public ActorTemporalFrame veiled$actorMotion() {
        return veiled$actorMotion;
    }

    @Inject(method = "beginLevelRendering", at = @At("HEAD"))
    private void veiled$freezeFrame(CallbackInfo callback) {
        if (ClientTemporalFrame.transparencyMode() != null) {
            veiled$diagnostics = ShaderRuntimeDiagnostics.INVALID;
        }

        if (veiled$requestsTaa == null) {
            var options = pack.getShaderPackOptions();
            veiled$hostPack = VeiledPackIdentity.inspect(options.getIncludes()) == VeiledPackIdentity.HOST;
            veiled$requestsTaa = options.getOptionSet().isBooleanOption("VEILED_TAA")
                && veiled$hostPack
                && pack.hasFeature(FeatureFlags.PER_BUFFER_BLENDING) && FeatureFlags.PER_BUFFER_BLENDING.isUsable()
                && options.getOptionValues().getBooleanValueOrDefault("VEILED_TAA");
            veiled$reflectionDenoise = options.getOptionSet().isBooleanOption("VEILED_REFLECTION_DENOISE")
                && options.getOptionValues().getBooleanValueOrDefault("VEILED_REFLECTION_DENOISE");
            veiled$directHistory = options.getOptionSet().isBooleanOption("VEILED_DIRECT_LIGHT_HISTORY")
                && options.getOptionValues().getBooleanValueOrDefault("VEILED_DIRECT_LIGHT_HISTORY");
            if (options.getOptionSet().isBooleanOption("VEILED_FOG_VOLUME")
                    && options.getOptionValues().getBooleanValueOrDefault("VEILED_FOG_VOLUME")
                    && veiled$hostPack) {
                boolean high = "1".equals(options.getOptionValues().getStringValueOrDefault("FOG_VOLUME_LAYOUT"));
                veiled$fogVolumeWidth = high ? RendererContract.FOG_VOLUME_WIDTH_1 : RendererContract.FOG_VOLUME_WIDTH_0;
                veiled$fogVolumeHeight = high ? RendererContract.FOG_VOLUME_HEIGHT_1 : RendererContract.FOG_VOLUME_HEIGHT_0;
            }
            veiled$usesLpv = options.getOptionSet().isBooleanOption("VEILED_LPV")
                && options.getOptionValues().getBooleanValueOrDefault("VEILED_LPV");
        }

        var client = Minecraft.getInstance();
        var target = client.gameRenderer.mainRenderTarget();
        boolean contract = veiled$requestsTaa && veiled$taaTargetsMatch(target.width, target.height);
        if (veiled$requestsTaa && !contract && !veiled$reportedTaaTargetFailure) {
            veiled$reportedTaaTargetFailure = true;
            LogUtils.getLogger().warn("Veiled TAA disabled because the allocated Iris targets do not match the pack contract");
        }
        boolean historyRequested = veiled$reflectionDenoise || veiled$directHistory;
        boolean opticalHistory = contract && historyRequested && veiled$opticalHistoryTargetsMatch(target.width, target.height);
        if (historyRequested && !opticalHistory && !veiled$reportedReflectionTargetFailure) {
            veiled$reportedReflectionTargetFailure = true;
            LogUtils.getLogger().warn("Veiled optical reconstruction disabled because the allocated Iris targets do not match");
        }
        boolean fog = veiled$fogVolumeWidth > 0 && renderTargets.getRenderTargetCount() >= 16
            && veiled$targetMatches(renderTargets.get(14), InternalTextureFormat.RGBA16F, veiled$fogVolumeWidth, veiled$fogVolumeHeight)
            && veiled$targetMatches(renderTargets.get(15), InternalTextureFormat.RGBA32F, veiled$fogVolumeWidth, veiled$fogVolumeHeight);
        if (veiled$fogVolumeWidth > 0 && !fog && !veiled$reportedFogVolumeTargetFailure) {
            veiled$reportedFogVolumeTargetFailure = true;
            LogUtils.getLogger().warn("Veiled fog volume disabled because the allocated Iris targets do not match");
        }
        float shadowCoverage = veiled$shadowCoverage();
        ClientRenderView.recordShadowCoverage(shadowCoverage);
        ClientTemporalFrame.freeze(this, contract, contract && !veiled$usesLpv, opticalHistory, fog,
            SystemTimeUniforms.COUNTER.getAsInt(), target.width, target.height, shadowCoverage);
        var frame = ClientTemporalFrame.current();
        if (frame.active()) GuidanceTemporalUniform.prepare(frame);
    }

    @Inject(method = "finalizeLevelRendering", at = @At("RETURN"))
    private void veiled$publishDiagnostics(CallbackInfo callback) {
        var transparency = ClientTemporalFrame.transparencyMode();
        long viewSerial = ClientRenderView.serial();
        var level = Minecraft.getInstance().level;
        if (transparency == null || viewSerial == 0 || !veiled$hostPack || level == null) return;

        if (veiled$effectiveOptions == null) {
            var options = pack.getShaderPackOptions();
            var values = options.getOptionValues();
            var effective = new HashMap<String, String>();
            options.getOptionSet().getBooleanOptions().keySet()
                .forEach(name -> effective.put(name, Boolean.toString(values.getBooleanValueOrDefault(name))));
            options.getOptionSet().getStringOptions().keySet()
                .forEach(name -> effective.put(name, values.getStringValueOrDefault(name)));
            veiled$effectiveOptions = Map.copyOf(effective);
            veiled$pipelineSerial = ++veiled$nextPipelineSerial;
        }
        if (veiled$diagnosticWorld.get() != level) {
            veiled$diagnosticWorld = new WeakReference<>(level);
        }
        Map<String, String> failures = pack instanceof IrisShaderOptionsAccess access
            ? access.veiled$shaderOptionFailures() : Map.of();
        var frame = ClientTemporalFrame.current();
        veiled$diagnostics = new ShaderRuntimeDiagnostics(true, veiled$pipelineSerial, viewSerial,
            SystemTimeUniforms.COUNTER.getAsInt(), RendererContract.ABI, ClientShaderHistory.opticalEpoch(),
            veiled$effectiveOptions, failures, frame.active(), frame.opticalHistoryTargetsReady(),
            frame.fogVolumeTargetsReady(), transparency);
    }

    @Override
    public ShaderRuntimeDiagnostics veiled$runtimeDiagnostics() {
        var level = Minecraft.getInstance().level;
        if (level == null || veiled$diagnosticWorld.get() != level) {
            veiled$diagnostics = ShaderRuntimeDiagnostics.INVALID;
        }
        return veiled$diagnostics;
    }

    @Unique
    private boolean veiled$taaTargetsMatch(int width, int height) {
        return veiled$targetMatches(renderTargets.get(2), InternalTextureFormat.RGBA16F, width, height)
            && veiled$targetMatches(renderTargets.get(3), InternalTextureFormat.RGBA32F, width, height)
            && veiled$targetMatches(renderTargets.get(9), InternalTextureFormat.RGBA32F, width, height)
            && veiled$targetMatches(renderTargets.get(11), InternalTextureFormat.R16F, width, height)
            && veiled$targetMatches(renderTargets.get(16), InternalTextureFormat.RGBA32F,
                RendererContract.TAA_DESCRIPTOR_WIDTH, 1)
            && (renderTargets.getRenderTargetCount() <= 24
                || veiled$targetMatches(renderTargets.get(24), InternalTextureFormat.RGBA32F, width, height));
    }

    @Unique
    private boolean veiled$opticalHistoryTargetsMatch(int width, int height) {
        if (renderTargets.getRenderTargetCount() < 32) return false;
        for (int target = 25; target <= 31; target++) {
            boolean half = target == 25 || target == 28 || (target == 27 && veiled$directHistory && !veiled$reflectionDenoise);
            var format = half ? InternalTextureFormat.RGBA16F : InternalTextureFormat.RGBA32F;
            if (!veiled$targetMatches(renderTargets.get(target), format, width, height)) return false;
        }
        return true;
    }

    @Unique
    private static boolean veiled$targetMatches(RenderTarget target, InternalTextureFormat format, int width, int height) {
        return target != null && target.getInternalFormat() == format
            && target.getWidth() == width && target.getHeight() == height;
    }

    @Unique
    private float veiled$shadowCoverage() {
        int chunks = IrisVideoSettings.getOverriddenShadowDistance(IrisVideoSettings.shadowDistance);
        if (chunks == 0 || !shadowDirectives.isShadowEnabled().orElse(true)) return -1.0f;

        float terrain = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0f;
        float multiplier = shadowDirectives.getDistanceRenderMul();
        var culling = shadowDirectives.getCullingState();
        float distance = culling == ShadowCullState.SAFE_ZONE
            ? shadowDirectives.getVoxelDistance() * (multiplier < 0.0f ? 1.0f : multiplier)
            : (multiplier >= 0.0f ? shadowDirectives.getDistance() * multiplier
                : (culling == ShadowCullState.DISTANCE ? terrain : chunks * 16.0f));
        float covered = Math.min(terrain, distance) - 2.0f;
        return covered > 0.0f ? covered : -1.0f;
    }

    @Override
    public GlFramebuffer veiled$guidanceMask() {
        var pipeline = (IrisRenderingPipeline) (Object) this;
        var flipped = pipeline.getFlippedAfterTranslucent();
        var target = renderTargets.get(11);
        int maskTexture = flipped.contains(11) ? target.getAltTexture() : target.getMainTexture();
        var depth = renderTargets.getDepthTexture();
        int width = renderTargets.getCurrentWidth();
        int height = renderTargets.getCurrentHeight();

        if (veiled$mask == null || depth != veiled$maskDepth || maskTexture != veiled$maskTexture
                || width != veiled$maskWidth || height != veiled$maskHeight) {
            veiled$destroyMask();
            veiled$mask = renderTargets.createGbufferFramebuffer(flipped, new int[]{11});
            veiled$maskDepth = depth;
            veiled$maskTexture = maskTexture;
            veiled$maskWidth = width;
            veiled$maskHeight = height;
        }
        return veiled$mask;
    }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void veiled$dispose(CallbackInfo callback) {
        veiled$diagnostics = ShaderRuntimeDiagnostics.INVALID;
        veiled$destroyMask();
        if (veiled$actorMotion != null) veiled$actorMotion.close();
    }

    @Unique
    private void veiled$destroyMask() {
        if (veiled$mask != null) {
            renderTargets.destroyFramebuffer(veiled$mask);
            veiled$mask = null;
        }
    }
}

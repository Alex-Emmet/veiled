package net.methanium.veiled.mixin.client.atmosphere;

import com.mojang.logging.LogUtils;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.state.FogMode;
import net.irisshaders.iris.gl.state.ValueUpdateNotifier;
import net.irisshaders.iris.gl.uniform.DynamicUniformHolder;
import net.irisshaders.iris.gl.uniform.UniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.shaderpack.properties.PackDirectives;
import net.irisshaders.iris.uniforms.FrameUpdateNotifier;
import net.methanium.veiled.client.atmosphere.ClientLanternProxy;
import net.methanium.veiled.client.atmosphere.ClientRendererParameters;
import net.methanium.veiled.client.atmosphere.ClientShaderAtmosphere;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.RendererRuntimeSetting;
import net.methanium.veiled.client.atmosphere.reflection.ReflectionControlAtlas;
import net.methanium.veiled.client.atmosphere.scene.ClientRenderView;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;
import net.methanium.veiled.client.atmosphere.scene.OpticalChangePublication;
import net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import net.methanium.veiled.client.atmosphere.temporal.HandTemporalFrame;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CommonUniforms", remap = false)
abstract class IrisAtmosphereUniformMixin {
    @Unique
    private static boolean veiled$loggedRegistration;

    @Inject(method = "getRainStrength", at = @At("HEAD"), cancellable = true)
    private static void veiled$freezeRain(CallbackInfoReturnable<Float> callback) {
        var atmosphere = MinecraftPanoramaCapture.atmosphere();
        if (atmosphere != null) callback.setReturnValue(atmosphere.rain());
    }

    @Inject(method = "getSkyColor", at = @At("HEAD"), cancellable = true)
    private static void veiled$freezeSkyColor(CallbackInfoReturnable<Vector3d> callback) {
        var atmosphere = MinecraftPanoramaCapture.atmosphere();
        if (atmosphere != null) {
            var color = atmosphere.sky();
            callback.setReturnValue(new Vector3d(color.x, color.y, color.z));
        }
    }

    @Inject(method = "addDynamicUniforms", at = @At("TAIL"))
    private static void veiled$registerForwardStage(DynamicUniformHolder uniforms, FogMode fog, CallbackInfo callback) {
        ValueUpdateNotifier draw = listener -> {};
        uniforms.uniform1i("veiledForwardPass", () ->
            Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline
                && !pipeline.isBeforeTranslucent ? 1 : 0, draw);
        uniforms.uniform1i("veiledReflectionBlockAtlas", ReflectionControlAtlas::boundBlockAtlas,
            ReflectionControlAtlas::onAlbedoChanged);
        // Feature preparation publishes water coverage after Iris samples its per-frame uniforms.
        uniforms.uniform1i("veiledWaterLayerClear", () -> ClientRenderView.waterLayerClear() ? 1 : 0, draw);
        uniforms.uniform4i("veiledSceneExterior", IrisOpticalScene::exteriorDescriptor, draw);
        uniforms.uniform1i("veiledWaterTextCount", ClientRenderView::waterTextCount, draw);
        uniforms.uniform4i("veiledWaterTextDescriptor", ClientRenderView::waterTextDescriptor, draw);
        uniforms.uniform2f("veiledWaterTextRevision", ClientRenderView::waterTextRevision, draw);
        uniforms.uniformMatrix("veiledWaterTextProjection", ClientRenderView::waterTextProjection, draw);
        uniforms.uniformMatrix("veiledWaterTextModelView", ClientRenderView::waterTextModelView, draw);
        for (int index = 0; index < RendererContract.WATER_TEXT_RECTS; index++) {
            int slot = index;
            uniforms.uniform4f("veiledWaterTextBounds[" + slot + "]", () -> ClientRenderView.waterTextBounds(slot), draw);
        }
    }

    @Inject(method = "generalCommonUniforms(Lnet/irisshaders/iris/gl/uniform/UniformHolder;Lnet/irisshaders/iris/uniforms/FrameUpdateNotifier;Lnet/irisshaders/iris/shaderpack/properties/PackDirectives;)V",
        at = @At("TAIL"))
    private static void veiled$registerAtmosphere(UniformHolder uniforms, FrameUpdateNotifier notifier,
            PackDirectives directives, CallbackInfo callback) {
        uniforms.uniform2f(UniformUpdateFrequency.PER_FRAME, "veiledAtmosphere", ClientShaderAtmosphere::uniform);
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "veiledCloudScale", ClientShaderAtmosphere::cloudScale);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledBlockAtlasMip", ReflectionControlAtlas::blockAtlasMip);
        for (var setting : RendererRuntimeSetting.values()) {
            uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, setting.uniform(),
                () -> ClientRendererParameters.uniform(setting));
        }
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledPanoramaMoonPhase", () -> {
            var atmosphere = MinecraftPanoramaCapture.atmosphere();
            return atmosphere == null ? 0 : atmosphere.moonPhase() + 1;
        });
        uniforms.uniform2f(UniformUpdateFrequency.PER_FRAME, "veiledRenderEpoch", ClientShaderHistory::uniform);
        uniforms.uniform1i(UniformUpdateFrequency.ONCE, "veiledRendererAbi", () -> RendererContract.ABI);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledOpticalSceneReady", IrisOpticalScene::ready);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledCasterIndependentTerrain", IrisOpticalScene::casterIndependentTerrain);
        uniforms.uniform3i(UniformUpdateFrequency.PER_FRAME, "veiledOpticalSceneAnchor", IrisOpticalScene::viewAnchor);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledOpticalAnimatedAtlas", IrisOpticalScene::usesAnimatedAtlas);
        uniforms.uniform2f(UniformUpdateFrequency.PER_FRAME, "veiledOpticalWorldHeight", IrisOpticalScene::worldHeightRange);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledTraceSceneReady", IrisOpticalScene::traceable);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledSceneIncludesActors", IrisOpticalScene::includesActors);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledActorJournalUnavailable", IrisOpticalScene::actorJournalUnavailable);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledActorShadowHistoryStable", IrisOpticalScene::actorShadowHistoryStable);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledReflectionSceneSerial", IrisOpticalScene::reflectionSceneSerial);
        for (var stream : OpticalChangePublication.Stream.values()) {
            var name = stream.uniformPrefix();
            uniforms.uniform3i(UniformUpdateFrequency.PER_FRAME, name + "Min", () -> OpticalChangePublication.minimum(stream));
            uniforms.uniform3i(UniformUpdateFrequency.PER_FRAME, name + "Max", () -> OpticalChangePublication.maximum(stream));
            uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, name + "SectionCount",
                () -> OpticalChangePublication.sectionCount(stream));
            for (int slot = 0; slot < OpticalChangePublication.SECTIONS; slot++) {
                int index = slot;
                uniforms.uniform3i(UniformUpdateFrequency.PER_FRAME, name + "Sections[" + slot + "]",
                    () -> OpticalChangePublication.section(stream, index));
            }
        }
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledOpticalVisibilityRevision",
            OpticalChangePublication::visibilityRevision);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledOpticalHistoryGeneration", IrisOpticalScene::historyGeneration);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledOpticalSourceGeneration", IrisOpticalScene::sourceGeneration);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledHeldLanternProxyHands", ClientLanternProxy::proxyHands);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledHeldLanternFillHands", ClientLanternProxy::fillHands);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledLanternGeneration", IrisOpticalScene::lanternGeneration);
        uniforms.uniform2f(UniformUpdateFrequency.PER_FRAME, "veiledCloudShapeEpoch", ClientShaderHistory::cloudShapeEpoch);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledHandGuidance", HandTemporalFrame::supported);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledHandMotionValid", () -> HandTemporalFrame.motion().valid());
        uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "veiledHandPreviousView", () -> HandTemporalFrame.motion().currentToPrevious());
        uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "veiledHandPreviousProjection", () -> HandTemporalFrame.motion().previousProjection());
        uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "veiledCameraDelta", () -> ClientTemporalFrame.current().cameraDelta());
        uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "veiledTaaJitterUv", () -> ClientTemporalFrame.current().jitter());
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledOpticalHistoryTargetsReady",
            () -> ClientTemporalFrame.current().opticalHistoryTargetsReady());
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledLocalHistoryOpticalEpoch",
            () -> ClientTemporalFrame.current().localHistory().opticalEpoch());
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledLocalHistoryViewEpoch",
            () -> ClientTemporalFrame.current().localHistory().viewEpoch());
        uniforms.uniform2f(UniformUpdateFrequency.PER_FRAME, "veiledLocalHistoryPreviousJitter",
            () -> ClientTemporalFrame.current().localHistory().previousJitter());
        uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "veiledLocalHistoryCameraDelta",
            () -> ClientTemporalFrame.current().localHistory().cameraDelta());
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledFogVolumeTargetsReady",
            () -> ClientTemporalFrame.current().fogVolumeTargetsReady());
        uniforms.uniform2f(UniformUpdateFrequency.PER_FRAME, "veiledTaaEpoch", () -> ClientTemporalFrame.current().epoch());
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledTaaView", () -> ClientTemporalFrame.current().active());
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledTaaConsecutive", () -> ClientTemporalFrame.current().consecutive());
        uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "veiledTaaLocalLightMin", () -> ClientTemporalFrame.current().localLightMin());
        uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "veiledTaaLocalLightMax", () -> ClientTemporalFrame.current().localLightMax());
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledInteractiveView",
            () -> ClientTemporalFrame.current().interactive());
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "veiledCasterDistance",
            ClientRenderView::shadowCoverage);
        if (!veiled$loggedRegistration) {
            veiled$loggedRegistration = true;
            LogUtils.getLogger().info("Registered Veiled atmosphere and history uniforms with Iris");
        }
    }
}

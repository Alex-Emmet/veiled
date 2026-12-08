package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import java.util.HashSet;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.methanium.veiled.client.atmosphere.ClientLanternFrame;
import net.methanium.veiled.client.atmosphere.IrisGpuTimingAccess;
import net.methanium.veiled.client.atmosphere.IrisStructuralSettings;
import net.methanium.veiled.client.atmosphere.RendererReloadDiagnostics;
import net.methanium.veiled.client.atmosphere.scene.ClientRenderView;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame.TransparencyMode;
import net.methanium.veiled.client.atmosphere.temporal.IrisTemporalTargets;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.compat.IrisAdapterCompatibility;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelRenderer.class)
abstract class LevelTemporalFrameMixin {
    @Shadow @Final private LevelRenderState levelRenderState;
    @Shadow @Final private GameRenderer gameRenderer;

    @WrapMethod(method = "render")
    private void veiled$scopeTemporalView(GraphicsResourceAllocator allocator, boolean outline, CameraRenderState camera,
            GpuBufferSlice fog, Vector4f fogColor, boolean sky, boolean consistentDepth, Operation<Void> original) {
        try (var view = ClientRenderView.enter(camera, CapturePurpose.of(levelRenderState))) {
            boolean irisLoaded = IrisAdapterCompatibility.supported();
            boolean primary = irisLoaded && view.primary() && camera.initialized;
            // Iris can fall back during pipeline preparation before Minecraft starts drawing the world.
            if (primary && !IrisStructuralSettings.preparePrimaryFrame()) return;

            var transparency = levelRenderState.renderWireframeTerrain ? TransparencyMode.WIREFRAME
                : gameRenderer.useImprovedTransparency() ? TransparencyMode.IMPROVED : TransparencyMode.CLASSIC;
            ClientTemporalFrame.enter(camera, !view.primary(), transparency);
            ClientLanternFrame.enterView(camera, view.includesLanterns() && camera.initialized, !view.primary());
            var pipeline = irisLoaded ? Iris.getPipelineManager().getPipelineNullable() : null;
            var timing = pipeline instanceof IrisGpuTimingAccess access ? access.veiled$gpuTimings() : null;
            boolean timed = timing != null && timing.beginWorld();
            boolean complete = false;
            try {
                original.call(allocator, outline, camera, fog, fogColor, sky, consistentDepth);
                complete = !primary || !IrisStructuralSettings.primaryDrawFailed(Iris.getPipelineManager().getPipelineNullable());
            } finally {
                if (timed) timing.endWorld(complete);
                if (primary) {
                    var currentPipeline = Iris.getPipelineManager().getPipelineNullable();
                    RendererReloadDiagnostics.endPrimaryWorldRender(currentPipeline, complete);
                    if (complete) IrisStructuralSettings.primaryWorldRendered(currentPipeline);
                }
                ClientLanternFrame.leaveView();
                ClientTemporalFrame.leave();
            }
        }
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;prepareFrame(Lnet/minecraft/client/renderer/SubmitNodeStorage;)Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"))
    private FeatureRenderDispatcher.PreparedFrame veiled$captureActorPoses(FeatureRenderDispatcher dispatcher,
            SubmitNodeStorage storage, Operation<FeatureRenderDispatcher.PreparedFrame> original) {
        boolean classic = !gameRenderer.useImprovedTransparency() && !levelRenderState.renderWireframeTerrain;
        var collections = storage.getSubmitsPerOrder().values();
        boolean eligible = classic && collections.stream().noneMatch(collection ->
            !collection.shadows.isEmpty() || !collection.translucentModels.isEmpty() || !collection.translucentCustomGeometry.isEmpty()
                || !collection.shapeOutlines.isEmpty() || !collection.translucentGizmos.isEmpty()
                || !collection.translucentBlocksAndItems.isEmpty() || !collection.breakingOverlay.isEmpty()
                || !collection.waterMask.isEmpty()
                || !collection.alwaysOnTopGizmos.isEmpty() || !collection.outline.isEmpty());
        var forwardPhases = new HashSet<FeatureRenderPhase<?>>();
        if (eligible) {
            for (var collection : collections) {
                if (!collection.nameTags.isEmpty()) forwardPhases.add(collection.nameTags);
                if (!collection.texts.isEmpty()) forwardPhases.add(collection.texts);
                if (!collection.afterTerrain.isEmpty()) forwardPhases.add(collection.afterTerrain);
            }
            if (!storage.seeThrough().isEmpty()) forwardPhases.add(storage.seeThrough());
        }
        ClientRenderView.recordWaterLayer(eligible && forwardPhases.isEmpty());

        var camera = ClientTemporalFrame.currentCamera();
        if (camera == null || !camera.initialized || !classic
                || !(Iris.getPipelineManager().getPipelineNullable() instanceof IrisTemporalTargets targets)) {
            return original.call(dispatcher, storage);
        }

        int frameCounter = SystemTimeUniforms.COUNTER.getAsInt();
        if (!forwardPhases.isEmpty()) {
            var target = gameRenderer.mainRenderTarget();
            ClientRenderView.beginWaterText(forwardPhases, CapturedRenderingState.INSTANCE.getGbufferProjection(),
                frameCounter, target.width, target.height);
        }
        var actors = targets.veiled$actorMotion();
        if (actors != null) actors.begin(frameCounter, camera.projectionMatrix);
        boolean prepared = false;
        try {
            var frame = original.call(dispatcher, storage);
            prepared = true;
            return frame;
        } finally {
            if (actors != null) actors.finish(prepared);
            ClientRenderView.finishWaterText(prepared);
        }
    }
}

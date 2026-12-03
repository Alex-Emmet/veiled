package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.methanium.veiled.client.atmosphere.IrisGpuTimingAccess;
import net.methanium.veiled.client.atmosphere.ClientLanternFrame;
import net.methanium.veiled.client.atmosphere.scene.ClientRenderView;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import net.methanium.veiled.client.atmosphere.temporal.IrisTemporalTargets;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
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
            ClientTemporalFrame.enter(camera, !view.primary(),
                !gameRenderer.useImprovedTransparency() && !levelRenderState.renderWireframeTerrain);
            ClientLanternFrame.enterView(camera, view.includesLanterns() && camera.initialized, !view.primary());
            var timing = FabricLoader.getInstance().isModLoaded("iris")
                    && Iris.getPipelineManager().getPipelineNullable() instanceof IrisGpuTimingAccess access
                ? access.veiled$gpuTimings() : null;
            boolean timed = timing != null && timing.beginWorld();
            boolean complete = false;
            try {
                original.call(allocator, outline, camera, fog, fogColor, sky, consistentDepth);
                complete = true;
            } finally {
                if (timed) timing.endWorld(complete);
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
        ClientRenderView.recordWaterLayer(classic && storage.getSubmitsPerOrder().values().stream().noneMatch(collection ->
            !collection.shadows.isEmpty() || !collection.translucentModels.isEmpty() || !collection.nameTags.isEmpty()
                || !collection.texts.isEmpty() || !collection.translucentCustomGeometry.isEmpty()
                || !collection.shapeOutlines.isEmpty() || !collection.translucentGizmos.isEmpty()
                || !collection.translucentBlocksAndItems.isEmpty() || !collection.breakingOverlay.isEmpty()
                || !collection.waterMask.isEmpty()));
        var camera = ClientTemporalFrame.currentCamera();
        if (camera == null || !camera.initialized || !classic || !FabricLoader.getInstance().isModLoaded("iris")
                || !(Iris.getPipelineManager().getPipelineNullable() instanceof IrisTemporalTargets targets)) {
            return original.call(dispatcher, storage);
        }

        var actors = targets.veiled$actorMotion();
        if (actors == null) return original.call(dispatcher, storage);

        actors.begin(SystemTimeUniforms.COUNTER.getAsInt(), camera.projectionMatrix);
        boolean prepared = false;
        try {
            var frame = original.call(dispatcher, storage);
            prepared = true;
            return frame;
        } finally {
            actors.finish(prepared);
        }
    }
}

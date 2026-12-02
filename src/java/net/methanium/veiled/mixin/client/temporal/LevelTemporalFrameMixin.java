package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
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
        var capture = CapturePurpose.of(levelRenderState);
        ClientTemporalFrame.enter(camera, camera.isPanoramicMode || (capture != null && capture.omitsGuidance()),
            !gameRenderer.useImprovedTransparency() && !levelRenderState.renderWireframeTerrain);
        try {
            original.call(allocator, outline, camera, fog, fogColor, sky, consistentDepth);
        } finally {
            ClientTemporalFrame.leave();
        }
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;prepareFrame(Lnet/minecraft/client/renderer/SubmitNodeStorage;)Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"))
    private FeatureRenderDispatcher.PreparedFrame veiled$captureActorPoses(FeatureRenderDispatcher dispatcher,
            SubmitNodeStorage storage, Operation<FeatureRenderDispatcher.PreparedFrame> original) {
        var camera = ClientTemporalFrame.currentCamera();
        if (camera == null || !camera.initialized || gameRenderer.useImprovedTransparency()
                || levelRenderState.renderWireframeTerrain || !FabricLoader.getInstance().isModLoaded("iris")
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

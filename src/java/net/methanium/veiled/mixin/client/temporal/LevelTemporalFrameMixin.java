package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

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
}

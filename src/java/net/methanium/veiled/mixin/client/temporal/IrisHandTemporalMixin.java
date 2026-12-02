package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.methanium.veiled.client.atmosphere.temporal.HandTemporalFrame;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pathways.HandRenderer", remap = false)
abstract class IrisHandTemporalMixin {
    @WrapMethod(method = "renderSolid")
    private void veiled$scopeHandHistory(Matrix4fc position, float partialTick, Camera camera,
            CameraRenderState state, GameRenderer renderer, WorldRenderingPipeline pipeline, Operation<Void> original) {
        HandTemporalFrame.begin(renderer.gameRenderState().levelRenderState.playerRenderState);
        boolean rendered = false;
        try {
            original.call(position, partialTick, camera, state, renderer, pipeline);
            rendered = true;
        } finally {
            HandTemporalFrame.end(rendered);
        }
    }

    @ModifyArg(method = "setupGlState", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"))
    private Matrix4f veiled$captureHandProjection(Matrix4f projection) {
        HandTemporalFrame.captureProjection(projection);
        return projection;
    }
}

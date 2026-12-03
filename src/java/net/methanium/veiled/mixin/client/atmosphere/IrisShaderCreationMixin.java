package net.methanium.veiled.mixin.client.atmosphere;

import net.irisshaders.iris.pipeline.programs.ShaderSupplier;
import org.lwjgl.sdl.SDLEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
abstract class IrisShaderCreationMixin {
    @Inject(method = "createShader(Ljava/lang/String;Lnet/irisshaders/iris/pipeline/programs/ShaderKey;"
        + "Lnet/irisshaders/iris/shaderpack/programs/ProgramSource;Lnet/irisshaders/iris/shaderpack/loading/ProgramId;"
        + "Lnet/irisshaders/iris/gl/blending/AlphaTest;Lcom/mojang/renderpearl/api/vertex/VertexFormat;"
        + "Lnet/irisshaders/iris/gl/state/FogMode;ZZZZZLnet/irisshaders/iris/pipeline/transform/Patch;)"
        + "Lnet/irisshaders/iris/pipeline/programs/ShaderSupplier;", at = @At("HEAD"))
    private void veiled$pumpWindowEvents(CallbackInfoReturnable<ShaderSupplier> callback) {
        // Framebuffer creation can wait for the previous shader's link on the driver thread.
        SDLEvents.SDL_PumpEvents();
    }
}

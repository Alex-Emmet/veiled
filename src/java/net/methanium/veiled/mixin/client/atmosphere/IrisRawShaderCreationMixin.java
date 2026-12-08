package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.irisshaders.iris.pipeline.programs.ShaderCreator;
import net.methanium.veiled.client.atmosphere.IrisPipelineConstruction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ShaderCreator.class, remap = false)
abstract class IrisRawShaderCreationMixin {
    @ModifyExpressionValue(method = "link", at = @At(value = "INVOKE",
        target = "Lcom/mojang/renderpearl/backend/opengl/GlStateManager;glCreateProgram()I"))
    private static int veiled$recordProgram(int program) {
        IrisPipelineConstruction.trackRawProgram(program);
        return program;
    }

    @ModifyExpressionValue(method = "createShader", at = @At(value = "INVOKE",
        target = "Lcom/mojang/renderpearl/backend/opengl/GlStateManager;glCreateShader(I)I"))
    private static int veiled$recordRawStage(int shader) {
        IrisPipelineConstruction.trackRawShader(shader);
        return shader;
    }
}

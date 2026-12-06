package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.irisshaders.iris.pipeline.programs.PartialShader;
import net.methanium.veiled.client.atmosphere.IrisPipelineConstruction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = PartialShader.class, remap = false)
abstract class IrisRawShaderReleaseMixin {
    @WrapOperation(method = "detachIfValid", at = @At(value = "INVOKE",
        target = "Lcom/mojang/renderpearl/backend/opengl/GlStateManager;glDeleteShader(I)V"))
    private static void veiled$forgetDeletedShader(int shader, Operation<Void> original) {
        original.call(shader);
        IrisPipelineConstruction.untrackRawShader(shader);
    }
}

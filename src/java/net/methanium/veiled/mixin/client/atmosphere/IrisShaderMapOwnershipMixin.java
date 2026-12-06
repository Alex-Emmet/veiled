package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.backend.opengl.GlProgram;
import java.util.function.Consumer;
import java.util.function.Function;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.pipeline.programs.ShaderMap;
import net.irisshaders.iris.pipeline.programs.ShaderSupplier;
import net.methanium.veiled.client.atmosphere.IrisPipelineConstruction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ShaderMap.class, remap = false)
abstract class IrisShaderMapOwnershipMixin {
    @Inject(method = "lambda$new$0", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
        target = "Ljava/util/function/Consumer;accept(Ljava/lang/Object;)V"))
    private void veiled$forgetAdoptedProgram(Function<ShaderSupplier, Boolean> discard, Consumer<GlProgram> adopt,
            ShaderKey key, ShaderSupplier shader, CallbackInfo callback) {
        IrisPipelineConstruction.untrackRawProgram(shader.id().program());
    }

    @WrapOperation(method = "lambda$new$0", at = @At(value = "INVOKE",
        target = "Lcom/mojang/renderpearl/backend/opengl/GlStateManager;glDeleteProgram(I)V"))
    private void veiled$forgetDeletedProgram(int program, Operation<Void> original) {
        original.call(program);
        IrisPipelineConstruction.untrackRawProgram(program);
    }
}

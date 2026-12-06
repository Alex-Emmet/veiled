package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.irisshaders.iris.gl.shader.GlShader;
import net.irisshaders.iris.gl.shader.ShaderType;
import net.methanium.veiled.client.atmosphere.IrisPipelineConstruction;
import org.lwjgl.opengl.GL20C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

// Iris throws on a failed compile before the shader object has an owner, so the failed name is deleted here.
@Mixin(value = GlShader.class, remap = false)
abstract class IrisShaderCleanupMixin {
    @Unique private static final ThreadLocal<int[]> veiled$created = ThreadLocal.withInitial(() -> new int[1]);

    @ModifyExpressionValue(method = "createShader", at = @At(value = "INVOKE",
        target = "Lcom/mojang/renderpearl/backend/opengl/GlStateManager;glCreateShader(I)I"))
    private static int veiled$recordShader(int shader) {
        veiled$created.get()[0] = shader;
        return shader;
    }

    @WrapMethod(method = "createShader")
    private static int veiled$deleteFailedShader(ShaderType type, String name, String source, Operation<Integer> original) {
        return IrisPipelineConstruction.deletingOnFailure(veiled$created.get(), () -> original.call(type, name, source), GL20C::glDeleteShader);
    }
}

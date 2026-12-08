package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.irisshaders.iris.gl.shader.GlShader;
import net.irisshaders.iris.gl.shader.ProgramCreator;
import net.methanium.veiled.client.atmosphere.IrisPipelineConstruction;
import org.lwjgl.opengl.GL20C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

// Iris throws on a failed link before the program name has an owner, so the failed name is deleted here.
@Mixin(value = ProgramCreator.class, remap = false)
abstract class IrisProgramCreatorCleanupMixin {
    @Unique private static final ThreadLocal<int[]> veiled$created = ThreadLocal.withInitial(() -> new int[1]);

    @ModifyExpressionValue(method = "create", at = @At(value = "INVOKE",
        target = "Lcom/mojang/renderpearl/backend/opengl/GlStateManager;glCreateProgram()I"))
    private static int veiled$recordProgram(int program) {
        veiled$created.get()[0] = program;
        return program;
    }

    @WrapMethod(method = "create")
    private static int veiled$deleteFailedProgram(String name, GlShader[] shaders, Operation<Integer> original) {
        return IrisPipelineConstruction.deletingOnFailure(veiled$created.get(), () -> original.call(name, shaders), GL20C::glDeleteProgram);
    }
}

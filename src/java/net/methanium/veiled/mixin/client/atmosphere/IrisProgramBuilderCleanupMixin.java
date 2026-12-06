package net.methanium.veiled.mixin.client.atmosphere;

import com.google.common.collect.ImmutableSet;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.irisshaders.iris.gl.program.ProgramBuilder;
import net.irisshaders.iris.gl.shader.GlShader;
import net.methanium.veiled.client.atmosphere.IrisPipelineConstruction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

// Iris destroys compiled stages only after a successful link, so a failed compile or link releases them here.
@Mixin(value = ProgramBuilder.class, remap = false)
abstract class IrisProgramBuilderCleanupMixin {
    @Unique private static final ThreadLocal<List<GlShader>> veiled$stages = new ThreadLocal<>();

    @ModifyExpressionValue(method = {"begin", "beginCompute"}, at = @At(value = "INVOKE", target =
        "Lnet/irisshaders/iris/gl/program/ProgramBuilder;buildShader(Lnet/irisshaders/iris/gl/shader/ShaderType;Ljava/lang/String;Ljava/lang/String;)Lnet/irisshaders/iris/gl/shader/GlShader;"))
    private static GlShader veiled$recordStage(GlShader shader) {
        var stages = veiled$stages.get();
        if (stages != null && shader != null) stages.add(shader);
        return shader;
    }

    @WrapOperation(method = {"begin", "beginCompute"}, at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/gl/shader/GlShader;destroy()V"))
    private static void veiled$forgetReleasedStage(GlShader shader, Operation<Void> original) {
        original.call(shader);
        var stages = veiled$stages.get();
        if (stages != null) stages.remove(shader);
    }

    @WrapMethod(method = "begin")
    private static ProgramBuilder veiled$releaseFailedStages(String name, String vertex, String geometry, String fragment,
            ImmutableSet<Integer> reserved, Operation<ProgramBuilder> original) {
        return veiled$releasingStages(() -> original.call(name, vertex, geometry, fragment, reserved));
    }

    @WrapMethod(method = "beginCompute")
    private static ProgramBuilder veiled$releaseFailedComputeStage(String name, String source, ImmutableSet<Integer> reserved,
            Operation<ProgramBuilder> original) {
        return veiled$releasingStages(() -> original.call(name, source, reserved));
    }

    // Stages Iris already destroyed were removed from the list, so each name is deleted once.
    @Unique
    private static ProgramBuilder veiled$releasingStages(Supplier<ProgramBuilder> build) {
        var previous = veiled$stages.get();
        // Room for every stage up front, so recording a compiled stage cannot fail to allocate.
        var stages = new ArrayList<GlShader>(3);
        veiled$stages.set(stages);
        try {
            return build.get();
        } catch (RuntimeException | Error failure) {
            for (int i = 0; i < stages.size(); i++) IrisPipelineConstruction.cleanUp(failure, stages.get(i)::destroy);
            throw failure;
        } finally {
            veiled$stages.set(previous);
        }
    }
}

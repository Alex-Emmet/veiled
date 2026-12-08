package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.irisshaders.iris.gl.shader.ShaderType;
import net.methanium.veiled.client.atmosphere.RendererReloadDiagnostics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.gl.shader.GlShader", remap = false)
abstract class IrisShaderCompileTimingMixin {
    @WrapMethod(method = "createShader")
    private static int veiled$recordCompile(ShaderType type, String name, String source, Operation<Integer> original) {
        try (var stage = RendererReloadDiagnostics.phase("iris_compile_shader", name)) {
            int shader = original.call(type, name, source);
            if (stage != null) stage.complete();
            return shader;
        }
    }
}

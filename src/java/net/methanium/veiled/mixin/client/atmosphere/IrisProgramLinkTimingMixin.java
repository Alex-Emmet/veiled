package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.irisshaders.iris.gl.shader.GlShader;
import net.methanium.veiled.client.atmosphere.RendererReloadDiagnostics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.gl.shader.ProgramCreator", remap = false)
abstract class IrisProgramLinkTimingMixin {
    @WrapMethod(method = "create")
    private static int veiled$recordLink(String name, GlShader[] shaders, Operation<Integer> original) {
        try (var stage = RendererReloadDiagnostics.phase("iris_link_program", name)) {
            int program = original.call(name, shaders);
            if (stage != null) stage.complete();
            return program;
        }
    }
}

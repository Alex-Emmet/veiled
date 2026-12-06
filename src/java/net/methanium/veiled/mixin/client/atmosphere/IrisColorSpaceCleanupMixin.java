package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;
import net.irisshaders.iris.gl.program.Program;
import net.irisshaders.iris.pathways.colorspace.ColorSpace;
import net.irisshaders.iris.pathways.colorspace.ColorSpaceFragmentConverter;
import net.methanium.veiled.client.atmosphere.IrisColorSpaceResources;
import net.methanium.veiled.client.atmosphere.IrisPipelineConstruction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = ColorSpaceFragmentConverter.class, remap = false)
abstract class IrisColorSpaceCleanupMixin implements IrisColorSpaceResources {
    @Shadow private Program program;
    @Shadow private GlFramebuffer framebuffer;
    @Shadow private int swapTexture;

    @WrapMethod(method = "rebuildProgram")
    private void veiled$releaseOnFailure(int width, int height, ColorSpace colorSpace, Operation<Void> original) {
        try {
            original.call(width, height, colorSpace);
        } catch (RuntimeException | Error failure) {
            IrisPipelineConstruction.cleanUp(failure, this::veiled$release);
            throw failure;
        }
    }

    @Override
    public void veiled$release() {
        if (program != null) {
            program.destroy();
            program = null;
        }
        if (framebuffer != null) {
            framebuffer.destroy();
            framebuffer = null;
        }
        if (swapTexture != 0) {
            GlStateManager._deleteTexture(swapTexture);
            swapTexture = 0;
        }
    }
}

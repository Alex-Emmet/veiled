package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.gl.IrisRenderSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

// Deleting a sampler unbinds it in GL, so Iris's cache must forget it before the name is reused.
@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlSampler")
abstract class IrisSamplerDeletionMixin {
    @Unique private static final boolean IRIS_LOADED = FabricLoader.getInstance().isModLoaded("iris");

    @WrapOperation(method = "close", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL33C;glDeleteSamplers(I)V"))
    private void veiled$deleteTrackedSampler(int sampler, Operation<Void> delete) {
        delete.call(sampler);
        if (IRIS_LOADED) IrisRenderSystem.unbindAllSamplers();
    }
}

package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.gl.IrisRenderSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

// Iris skips sampler binds its cache already holds, so vanilla binds must update that cache.
@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlCommandEncoder")
abstract class IrisSamplerCacheMixin {
    @Unique private static final boolean IRIS_LOADED = FabricLoader.getInstance().isModLoaded("iris");

    @WrapOperation(method = "setupDraw", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL33C;glBindSampler(II)V"))
    private void veiled$bindTrackedSampler(int unit, int sampler, Operation<Void> bind) {
        if (IRIS_LOADED) IrisRenderSystem.bindSamplerToUnit(unit, sampler);
        else bind.call(unit, sampler);
    }
}

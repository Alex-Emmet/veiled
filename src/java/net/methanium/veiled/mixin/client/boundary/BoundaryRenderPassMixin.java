package net.methanium.veiled.mixin.client.boundary;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.commands.RenderPass;
import net.methanium.veiled.client.boundary.BoundaryRenderer;
import net.methanium.veiled.client.boundary.IrisGuidancePass;
import net.methanium.veiled.client.navigation.NavigationSurfaceRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.WorldBorderRenderer;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.state.level.WorldBorderRenderState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

// Submit both guidance materials alongside the world border in classic transparency and every OIT stage.
@Mixin(LevelRenderer.class)
abstract class BoundaryRenderPassMixin {
    @Shadow @Final private LevelRenderState levelRenderState;

    @WrapOperation(method = "prepareTranslucents", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/WorldBorderRenderer;prepare(Lnet/minecraft/client/renderer/state/level/WorldBorderRenderState;Lnet/minecraft/world/phys/Vec3;DD)V"))
    private void veiled$prepareBoundary(WorldBorderRenderer border, WorldBorderRenderState state, Vec3 camera, double renderDistance,
            double depthFar, Operation<Void> original) {
        original.call(border, state, camera, renderDistance, depthFar);
        BoundaryRenderer.prepare(levelRenderState);
        NavigationSurfaceRenderer.prepare(levelRenderState);
    }

    @WrapOperation(method = "executeClassicTransparency", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/WorldBorderRenderer;render(Lnet/minecraft/client/renderer/state/level/WorldBorderRenderState;Lcom/mojang/renderpearl/api/commands/RenderPass;Lnet/minecraft/world/phys/Vec3;D)V"))
    private void veiled$renderBoundary(WorldBorderRenderer border, WorldBorderRenderState state, RenderPass pass, Vec3 camera,
            double renderDistance, Operation<Void> original) {
        original.call(border, state, pass, camera, renderDistance);
        IrisGuidancePass.render(pass);
    }

    @WrapOperation(method = "executeOit", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/WorldBorderRenderer;renderOit(Lnet/minecraft/client/renderer/state/level/WorldBorderRenderState;Lnet/minecraft/world/phys/Vec3;DLnet/minecraft/client/renderer/oit/OitStage;Lcom/mojang/renderpearl/api/commands/RenderPass;)V"))
    private void veiled$renderBoundaryOit(WorldBorderRenderer border, WorldBorderRenderState state, Vec3 camera, double renderDistance,
            OitStage stage, RenderPass pass, Operation<Void> original) {
        original.call(border, state, camera, renderDistance, stage, pass);
        BoundaryRenderer.renderOit(stage, pass);
        NavigationSurfaceRenderer.renderOit(stage, pass);
    }
}

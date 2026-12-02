package net.methanium.veiled.mixin.client.presentation;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.methanium.veiled.client.locator.ClientLocatorBarState;
import net.methanium.veiled.client.locator.LocatorMarkerRenderer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.contextualbar.LocatorBar;
import net.minecraft.resources.Identifier;
import net.minecraft.world.waypoints.TrackedWaypoint;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LocatorBar.class)
abstract class LocatorBarMixin {
    @WrapOperation(method = "lambda$extractRenderState$1", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIIII)V"))
    private void veiled$marker(GuiGraphicsExtractor graphics, RenderPipeline pipeline, Identifier sprite,
            int x, int y, int width, int height, int color, Operation<Void> original,
            @Local(argsOnly = true) TrackedWaypoint waypoint) {
        if (ClientLocatorBarState.presentation() == null) original.call(graphics, pipeline, sprite, x, y, width, height, color);
        else LocatorMarkerRenderer.render(graphics, sprite, x, y, color, waypoint);
    }

    @WrapOperation(method = "lambda$extractRenderState$1", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
    private void veiled$heightArrow(GuiGraphicsExtractor graphics, RenderPipeline pipeline, Identifier sprite,
            int x, int y, int width, int height, Operation<Void> original,
            @Local(argsOnly = true) TrackedWaypoint waypoint) {
        var state = ClientLocatorBarState.presentation();
        if (state != null && !state.mode().enabled()) return;
        if (state != null) {
            int extra = Math.max(0, (LocatorMarkerRenderer.size(waypoint) - 9 + 1) / 2);
            y += sprite.getPath().endsWith("arrow_up") ? -extra : extra;
        }
        original.call(graphics, pipeline, sprite, x, y, width, height);
    }
}

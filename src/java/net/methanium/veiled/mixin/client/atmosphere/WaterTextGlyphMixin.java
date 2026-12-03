package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.methanium.veiled.client.atmosphere.scene.ClientRenderView;
import net.minecraft.client.gui.font.TextRenderable;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.client.renderer.feature.TextFeatureRenderer$GlyphRenderer")
abstract class WaterTextGlyphMixin {
    @WrapOperation(method = "acceptRenderable", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/gui/font/TextRenderable;render(Lorg/joml/Matrix4fc;Lcom/mojang/blaze3d/vertex/VertexConsumer;IZ)V"))
    private void veiled$captureWaterText(TextRenderable text, Matrix4fc pose, VertexConsumer target, int light,
            boolean flat, Operation<Void> original) {
        original.call(text, pose, ClientRenderView.captureWaterText(pose, target), light, flat);
    }
}

package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.methanium.veiled.client.atmosphere.temporal.ActorTemporalFrame;
import net.methanium.veiled.client.atmosphere.temporal.HandTemporalFrame;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemFeatureRenderer.class)
abstract class ItemMotionFeatureMixin {
    @WrapOperation(method = "prepareMainSubmit", at = @At(value = "INVOKE",
        target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBakedQuad(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/resources/model/geometry/BakedQuad;Lcom/mojang/blaze3d/vertex/QuadInstance;)V"))
    private void veiled$tagOpaqueItem(VertexConsumer vertices, PoseStack.Pose pose, BakedQuad quad, QuadInstance data,
            Operation<Void> original, ItemFeatureRenderer.Submit submit, @Share("veiled$itemMotionTag") LocalIntRef savedTag) {
        int tag = savedTag.get();
        if (tag == 0) {
            HandTemporalFrame.captureItem(submit, pose.pose());
            tag = ActorTemporalFrame.tagItem(submit, pose.pose());
            if (tag == 0) tag = -1;
            savedTag.set(tag);
        }
        if (tag < 0) {
            original.call(vertices, pose, quad, data);
            return;
        }

        try (var vertexTag = ActorTemporalFrame.pushVertexTag(tag)) {
            original.call(vertices, pose, quad, data);
        }
    }
}

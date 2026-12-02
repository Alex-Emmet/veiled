package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.methanium.veiled.client.atmosphere.temporal.ActorTemporalFrame;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.ItemEntityRenderer;
import net.minecraft.client.renderer.entity.state.ItemEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ItemEntityRenderer.class)
abstract class ItemEntityMotionMixin {
    @WrapMethod(method = "submit(Lnet/minecraft/client/renderer/entity/state/ItemEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V")
    private void veiled$scopeItem(ItemEntityRenderState state, PoseStack pose, SubmitNodeCollector storage,
            CameraRenderState camera, Operation<Void> original) {
        try (var item = ActorTemporalFrame.beginItem(state)) {
            original.call(state, pose, storage, camera);
        }
    }
}

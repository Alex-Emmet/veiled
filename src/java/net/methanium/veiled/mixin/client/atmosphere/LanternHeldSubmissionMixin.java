package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.methanium.veiled.client.atmosphere.ClientLanternFrame;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemInHandLayer.class)
abstract class LanternHeldSubmissionMixin {
    @WrapOperation(method = "submitArmWithItem", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"))
    private void veiled$captureHeldLantern(ItemStackRenderState item, PoseStack pose, SubmitNodeCollector output,
            int light, int overlay, int outline, Operation<Void> submit, ArmedEntityRenderState state,
            ItemStackRenderState heldRenderState, ItemStack heldStack, HumanoidArm arm) {
        ClientLanternFrame.beginHand(arm == state.mainArm ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND, heldStack);
        try {
            submit.call(item, pose, output, light, overlay, outline);
        } finally {
            ClientLanternFrame.endHand();
        }
    }
}

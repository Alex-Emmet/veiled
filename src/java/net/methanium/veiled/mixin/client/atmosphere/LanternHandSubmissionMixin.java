package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.methanium.veiled.client.atmosphere.ClientLanternFrame;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FirstPersonHandsAndItemsRenderer.class)
abstract class LanternHandSubmissionMixin {
    @WrapOperation(method = "submitHandsWithItems", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/FirstPersonHandsAndItemsRenderer;submitArmWithItem(Lnet/minecraft/client/renderer/state/level/PlayerRenderState;Lnet/minecraft/client/renderer/state/level/FirstPersonHandsAndItemsRenderState;FFLnet/minecraft/world/InteractionHand;FLnet/minecraft/world/item/ItemStack;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"))
    private void veiled$captureLanternHand(FirstPersonHandsAndItemsRenderer renderer, PlayerRenderState player,
            FirstPersonHandsAndItemsRenderState hands, float ticks, float pitch, InteractionHand hand, float swing,
            ItemStack stack, float swap, PoseStack pose, SubmitNodeCollector collector, int light, Operation<Void> submit) {
        boolean replay = ClientLanternFrame.isReplay(collector);
        if (replay && !ClientLanternFrame.authorizedHand(hand, stack)) return;
        submit.call(renderer, player, hands, ticks, pitch, hand, swing, stack, swap, pose, collector, light);
        if (replay) ClientLanternFrame.captureHand(hand);
    }
}

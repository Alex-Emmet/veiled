package net.methanium.veiled.mixin.client.temporal;

import com.mojang.blaze3d.vertex.PoseStack;
import net.methanium.veiled.client.atmosphere.temporal.HandTemporalFrame;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.entity.HumanoidArm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FirstPersonHandsAndItemsRenderer.class)
abstract class BareHandPoseMixin {
    @Inject(method = "renderPlayerHand", at = @At("HEAD"))
    private void veiled$captureArmPose(PoseStack pose, SubmitNodeCollector submits, int light,
            HumanoidArm arm, PlayerRenderState player, CallbackInfo callback) {
        HandTemporalFrame.captureArm(pose.last().pose(), arm, player);
    }
}

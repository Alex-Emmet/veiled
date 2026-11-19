package net.methanium.veiled.mixin.client.observer;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.session.ClientAudienceState;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AvatarRenderer.class)
public abstract class ObserverAvatarRenderMixin {
    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V", at = @At("TAIL"))
    private void veiled$observerOpacity(Avatar avatar, AvatarRenderState state, float partialTick, CallbackInfo callback) {
        if (avatar instanceof Player target && ClientAudienceState.inObservedMatch()
                && ClientAudienceState.isOrdinaryObserver(target.getUUID())) {
            state.isInvisible = false;
            state.isInvisibleToPlayer = false;
        }
    }
}

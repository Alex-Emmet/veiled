package net.methanium.veiled.mixin.client.observer;

import net.methanium.veiled.server.observer.ObserverPortalCollisionPolicy;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class ObserverTeleportMixin {
    @Inject(method = "handleMovePlayer", at = @At("RETURN"))
    private void veiled$clearPredictedPhase(CallbackInfo callback) {
        var player = Minecraft.getInstance().player;
        if (player != null) ObserverPortalCollisionPolicy.clear(player);
    }
}

package net.methanium.veiled.mixin.observer;

import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public abstract class ObserverTrackingMixin {
    @Inject(method = "broadcastToPlayer", at = @At("HEAD"), cancellable = true)
    private void veiled$observerTracking(ServerPlayer viewer, CallbackInfoReturnable<Boolean> callback) {
        var subject = (ServerPlayer) (Object) this;
        var manager = ServerRuntime.find(subject.level().getServer());
        if (manager != null && !manager.visibility().mayTrack(subject.getUUID(), viewer.getUUID())) callback.setReturnValue(false);
    }
}

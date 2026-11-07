package net.methanium.veiled.mixin.client;

import net.methanium.veiled.client.hosting.PrivateHosting;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
public abstract class PrivateConnectionLifecycleMixin {
    @Inject(method = "initiateServerboundPlayConnection", at = @At("HEAD"))
    private void veiled$bindAttempt(CallbackInfo ci) { PrivateHosting.bind((Connection)(Object)this); }
    @Inject(method = "disconnect(Lnet/minecraft/network/DisconnectionDetails;)V", at = @At("HEAD"))
    private void veiled$closeAttempt(net.minecraft.network.DisconnectionDetails details,CallbackInfo ci) { PrivateHosting.disconnected((Connection)(Object)this); }
}

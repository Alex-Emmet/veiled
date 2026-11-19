package net.methanium.veiled.mixin.client.hosting;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.hosting.PrivateHosting;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
public abstract class PrivateConnectionLifecycleMixin {
    @Inject(method = "initiateServerboundPlayConnection", at = @At("HEAD"))
    private void veiled$bindAttempt(CallbackInfo ci) {
        var source=(Connection)(Object)this;
        var client=net.minecraft.client.Minecraft.getInstance();
        var owner=net.methanium.veiled.client.session.ClientRoomSession.token();
        if (client.isSameThread()) PrivateHosting.bind(source);
        else client.execute(() -> { if(owner.equals(net.methanium.veiled.client.session.ClientRoomSession.token()))PrivateHosting.bind(source); });
    }
    @Inject(method = "disconnect(Lnet/minecraft/network/DisconnectionDetails;)V", at = @At("HEAD"))
    private void veiled$closeAttempt(net.minecraft.network.DisconnectionDetails details,CallbackInfo ci) { PrivateHosting.disconnected((Connection)(Object)this); }
}

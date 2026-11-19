package net.methanium.veiled.mixin.hosting;

import com.mojang.authlib.services.ProfileResult;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.methanium.veiled.server.hosting.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(targets = "net.minecraft.server.network.ServerLoginPacketListenerImpl$1")
public abstract class HostingAuthenticatorMixin {
    @Shadow @Final private ServerLoginPacketListenerImpl this$0;

    @Redirect(method = "run", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;isSingleplayer()Z"))
    private boolean veiled$noOfflineFallback(MinecraftServer server) {
        return HostedServerContexts.get(server) == null && server.isSingleplayer();
    }

    @ModifyExpressionValue(method = "run", at = @At(value = "INVOKE", target = "Lcom/mojang/authlib/minecraft/SessionService;hasJoinedServer(Ljava/lang/String;Ljava/lang/String;Ljava/net/InetAddress;)Lcom/mojang/authlib/services/ProfileResult;"))
    private ProfileResult veiled$recordVerifiedAccount(ProfileResult result) {
        var login = (HostingLoginAccess) this$0;
        if (result != null) HostedAdmissions.verified(login.veiled$server(), login.veiled$connection(), result.profile());
        return result;
    }
}

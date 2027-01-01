package net.methanium.veiled.mixin.hosting;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.methanium.veiled.server.hosting.*;
import net.methanium.veiled.server.connection.MinecraftPlayerDataSave;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLoginPacketListenerImpl.class)
public abstract class HostingLoginMixin {
    @Shadow @Final private MinecraftServer server;
    @Shadow @Final private Connection connection;
    @Shadow public abstract void disconnect(Component reason);

    @Inject(method = "handleHello", at = @At("HEAD"), cancellable = true)
    private void veiled$bindSocket(net.minecraft.network.protocol.login.ServerboundHelloPacket packet, CallbackInfo ci) {
        if (!HostedAdmissions.beginLogin(server, connection)) {
            disconnect(Component.translatable("hosting.veiled.admission_failed"));
            ci.cancel();
        }
    }

    @Redirect(method = "handleHello", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;getSingleplayerProfile()Lcom/mojang/authlib/GameProfile;"))
    private GameProfile veiled$socketIsNotOwner(MinecraftServer server) {
        return HostedServerContexts.get(server) != null && !connection.isMemoryConnection() ? null : server.getSingleplayerProfile();
    }

    @ModifyExpressionValue(method = "handleHello", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;usesAuthentication()Z"))
    private boolean veiled$requireAuthentication(boolean original) {
        var context = HostedServerContexts.get(server);
        return context == null ? original : !context.access().get().settings().allowOfflineAccounts();
    }

    @Inject(method = "verifyLoginAndFinishConnectionSetup", at = @At("HEAD"), cancellable = true)
    private void veiled$verifiedIdentityOnly(GameProfile profile, CallbackInfo ci) {
        if (HostedServerContexts.get(server) != null && !connection.isMemoryConnection()) {
            HostedAdmissions.identifyOffline(server, connection, profile);
            if (!HostedAdmissions.isVerified(server, connection, profile)) {
                disconnect(Component.translatable("hosting.veiled.authentication_failed"));
                ci.cancel();
            }
        }
    }

    @ModifyExpressionValue(method = "verifyLoginAndFinishConnectionSetup", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/players/PlayerList;canPlayerLogin(Ljava/net/SocketAddress;Lnet/minecraft/server/players/NameAndId;)Lnet/minecraft/network/chat/Component;"))
    private Component veiled$checkManagedCapacity(Component error, GameProfile profile) {
        var full = Component.translatable("multiplayer.disconnect.server_full");
        if (HostedServerContexts.get(server) != null && !connection.isMemoryConnection()) {
            if (full.equals(error) && HostedAdmissions.replacingPlayer(server, connection)) error = null;
            if (error == null && !HostedAdmissions.hasAdmissionCapacity(server, connection, profile)) return full;
        }
        if (error == null && !MinecraftPlayerDataSave.forServer(server)
                .veiled$reserve(connection, profile.id(), server.getPlayerList().getMaxPlayers())) {
            return Component.translatable("disconnect.veiled.player_save_capacity");
        }
        return error;
    }

    @WrapOperation(method = "verifyLoginAndFinishConnectionSetup", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/players/PlayerList;disconnectAllPlayersWithProfile(Ljava/util/UUID;)Z"))
    private boolean veiled$deferManagedReplacement(PlayerList players, UUID account, Operation<Boolean> original) {
        return (HostedServerContexts.get(server) == null || connection.isMemoryConnection()) && original.call(players, account);
    }

    @Inject(method = "onDisconnect", at = @At("HEAD"))
    private void veiled$discardLogin(net.minecraft.network.DisconnectionDetails details, CallbackInfo ci) {
        HostedAdmissions.disconnected(server, connection);
        if (server.getPlayerList() != null) MinecraftPlayerDataSave.forServer(server).veiled$cancelUnplaced(connection);
    }
}

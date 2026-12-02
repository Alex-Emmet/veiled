package net.methanium.veiled.mixin.persistence;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.Consumer;
import net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess;
import net.methanium.veiled.server.connection.MinecraftPlayerDataSave;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.network.config.PrepareSpawnTask;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerConfigurationPacketListenerImpl.class)
public abstract class ConfigurationPersistenceMixin {
    @WrapOperation(method = "startNextTask", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/network/ConfigurationTask;start(Ljava/util/function/Consumer;)V"))
    private void veiled$claimBeforeSpawnData(ConfigurationTask task, Consumer<Packet<?>> sender, Operation<Void> original) {
        var self = (ServerConfigurationPacketListenerImpl) (Object) this;
        var access = (HostingCommonConnectionAccess) self;
        if (task instanceof PrepareSpawnTask) {
            var server = access.veiled$server();
            var connection = access.veiled$connection();
            var saves = MinecraftPlayerDataSave.forServer(server);
            if (!saves.veiled$reserve(connection, self.getOwner().id(), server.getPlayerList().getMaxPlayers())
                    || !saves.veiled$claimCapture(connection)) {
                saves.veiled$cancelUnplaced(connection);
                self.disconnect(Component.translatable("disconnect.veiled.player_save_capacity"));
                return;
            }
        }
        original.call(task, sender);
    }

    @Inject(method = "onDisconnect", at = @At("RETURN"))
    private void veiled$releaseUnplaced(DisconnectionDetails details, CallbackInfo ci) {
        var self = (ServerConfigurationPacketListenerImpl) (Object) this;
        var access = (HostingCommonConnectionAccess) self;
        MinecraftPlayerDataSave.forServer(access.veiled$server()).veiled$cancelUnplaced(access.veiled$connection());
    }
}

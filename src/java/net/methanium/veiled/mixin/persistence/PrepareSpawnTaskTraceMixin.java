package net.methanium.veiled.mixin.persistence;

import java.util.function.Consumer;

import net.methanium.veiled.Veiled;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.config.PrepareSpawnTask;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PrepareSpawnTask.class)
public abstract class PrepareSpawnTaskTraceMixin {
    @Inject(method = "start", at = @At("HEAD"))
    private void veiled$beforeStart(Consumer<Packet<?>> sender, CallbackInfo ci) {
        Veiled.LOGGER.debug("[LOGIN] PrepareSpawnTask.start BEGIN");
    }

    @Inject(method = "start", at = @At("RETURN"))
    private void veiled$afterStart(Consumer<Packet<?>> sender, CallbackInfo ci) {
        Veiled.LOGGER.debug("[LOGIN] PrepareSpawnTask.start END");
    }

    @Inject(method = "spawnPlayer", at = @At("HEAD"))
    private void veiled$beforeSpawnPlayer(Connection connection, CommonListenerCookie cookie,
            CallbackInfoReturnable<ServerPlayer> cir) {
        Veiled.LOGGER.debug("[LOGIN] PrepareSpawnTask.spawnPlayer BEGIN");
    }

    @Inject(method = "spawnPlayer", at = @At("RETURN"))
    private void veiled$afterSpawnPlayer(Connection connection, CommonListenerCookie cookie,
            CallbackInfoReturnable<ServerPlayer> cir) {
        ServerPlayer player = cir.getReturnValue();
        Veiled.LOGGER.debug("[LOGIN] PrepareSpawnTask.spawnPlayer END player={} level={}",
            player == null ? "<null>" : player.getGameProfile().name(),
            player == null ? "<null>" : player.level().dimension().identifier());
    }
}

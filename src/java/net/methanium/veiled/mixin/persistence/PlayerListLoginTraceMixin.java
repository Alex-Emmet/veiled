package net.methanium.veiled.mixin.persistence;

import net.methanium.veiled.Veiled;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerList.class)
public abstract class PlayerListLoginTraceMixin {
    @Inject(method = "placeNewPlayer", at = @At("HEAD"))
    private void veiled$beforePlaceNewPlayer(Connection connection, ServerPlayer player,
            CommonListenerCookie cookie, CallbackInfo ci) {
        Veiled.LOGGER.debug("[LOGIN] placeNewPlayer BEGIN player={} uuid={} level={}",
            player.getGameProfile().name(), player.getUUID(), player.level().dimension().identifier());
    }

    @Inject(method = "placeNewPlayer", at = @At("RETURN"))
    private void veiled$afterPlaceNewPlayer(Connection connection, ServerPlayer player,
            CommonListenerCookie cookie, CallbackInfo ci) {
        Veiled.LOGGER.debug("[LOGIN] placeNewPlayer END player={} uuid={} level={}",
            player.getGameProfile().name(), player.getUUID(), player.level().dimension().identifier());
    }
}

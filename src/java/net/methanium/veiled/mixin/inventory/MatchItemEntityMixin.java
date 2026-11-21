package net.methanium.veiled.mixin.inventory;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.lobby.LobbyInteractionPolicy;
import net.methanium.veiled.server.lobby.LobbyInteractionPolicy.Action;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemEntity.class)
public abstract class MatchItemEntityMixin {
    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void veiled$disableAutomaticPickup(Player player, CallbackInfo callback) {
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        var manager = ServerRuntime.find(serverPlayer.level().getServer());
        if (manager == null) return;
        if (LobbyInteractionPolicy.denies(manager, serverPlayer, Action.PICK_UP_ITEM)
                || manager.privateWaitingRestricted(serverPlayer) || manager.isActiveMatchLevel(serverPlayer.level())) callback.cancel();
    }
}

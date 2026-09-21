package net.methanium.veiled.mixin;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemEntity.class)
public abstract class ItemEntityMixin {
    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void veiled$preventPickup(Player player, CallbackInfo callback) {
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        var server = serverPlayer.level().getServer();
        if (server == null) return;
        GameManager manager = ServerRuntime.get(server);
        if (manager.inventoryRestricted(serverPlayer)) callback.cancel();
    }
}

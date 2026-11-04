package net.methanium.veiled.mixin;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemEntity.class)
public abstract class MatchItemEntityMixin {
    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void veiled$handleMatchItemPickup(Player player, CallbackInfo callback) {
        ItemEntity entity = (ItemEntity) (Object) this;
        String itemId = entity.getItem().get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE);
        if (itemId == null) return;
        callback.cancel();
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            net.methanium.veiled.server.item.WorldItemPersistence.pickup(entity, serverPlayer, itemId);
        }
    }
}

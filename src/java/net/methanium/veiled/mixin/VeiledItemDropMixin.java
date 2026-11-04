package net.methanium.veiled.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public abstract class VeiledItemDropMixin {
    @Inject(method = "drop(Lnet/minecraft/world/item/ItemStack;ZLnet/minecraft/util/Prediction;)Lnet/minecraft/world/entity/item/ItemEntity;",
        at = @At("RETURN"))
    private void veiled$persistMatchDrop(ItemStack stack, boolean thrown, net.minecraft.util.Prediction prediction,
            CallbackInfoReturnable<net.minecraft.world.entity.item.ItemEntity> callback) {
        net.methanium.veiled.server.item.WorldItemPersistence.dropped((ServerPlayer) (Object) this, stack, callback.getReturnValue());
    }
}

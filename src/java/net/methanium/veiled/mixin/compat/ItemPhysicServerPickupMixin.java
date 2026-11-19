package net.methanium.veiled.mixin.compat;

import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.server.item.physical.ItemPhysicCompatPolicy;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "team.creative.itemphysic.server.ItemPhysicServer", remap = false)
public abstract class ItemPhysicServerPickupMixin {
    @Inject(method = "playerPickup", at = @At("HEAD"), cancellable = true, remap = false)
    private static void veiled$blockIndependentPickup(ItemEntity entity, Player player, CallbackInfo ci) {
        if (player instanceof ServerPlayer serverPlayer
                && ItemPhysicCompatPolicy.blocksExternalTransfer(serverPlayer)) ci.cancel();
    }
}

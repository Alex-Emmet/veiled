package net.methanium.veiled.mixin.compat;

import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.server.item.physical.ItemPhysicCompatPolicy;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "team.creative.itemphysic.common.packet.PickupPacket", remap = false)
public abstract class ItemPhysicPickupPacketMixin {
    @Inject(method = "executeServer", at = @At("HEAD"), cancellable = true, remap = false)
    private void veiled$blockExternalPickup(ServerPlayer player, CallbackInfo ci) {
        if (ItemPhysicCompatPolicy.blocksExternalTransfer(player)) ci.cancel();
    }
}

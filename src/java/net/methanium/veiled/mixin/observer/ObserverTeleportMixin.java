package net.methanium.veiled.mixin.observer;

import net.methanium.veiled.server.observer.ObserverPortalCollisionPolicy;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ObserverTeleportMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "teleport(Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;)V", at = @At("HEAD"))
    private void veiled$clearPortalPhase(CallbackInfo callback) {
        ObserverPortalCollisionPolicy.clear(player);
        net.methanium.veiled.server.match.HouseOccupancyTracker.teleported(player);
    }
}

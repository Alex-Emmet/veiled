package net.methanium.veiled.mixin.movement;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.methanium.veiled.server.spatial.ServerBoundaryCollision;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class BoundaryMovePacketMixin {
    @Shadow public ServerPlayer player;

    @Shadow public abstract void teleport(double x, double y, double z, float yRot, float xRot);

    // Vanilla would snap to the claimed coordinates after move(); keep the clipped pose and resynchronize through a teleport.
    @WrapOperation(method = "handlePlayerPositionChange", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerPlayer;absSnapTo(DDDFF)V"))
    private void veiled$acceptBoundedPose(ServerPlayer target, double x, double y, double z, float yRot, float xRot,
            Operation<Void> original) {
        if (ServerBoundaryCollision.acceptsClaim(target, x, y, z)) {
            original.call(target, x, y, z, yRot, xRot);
            return;
        }
        original.call(target, target.getX(), target.getY(), target.getZ(), yRot, xRot);
        teleport(target.getX(), target.getY(), target.getZ(), yRot, xRot);
    }

    @WrapOperation(method = "handleMoveVehicle", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;isEntityCollidingWithAnythingNew(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;DDD)Z"))
    private boolean veiled$validateVehicleClaim(ServerGamePacketListenerImpl listener, net.minecraft.world.level.LevelReader level,
            net.minecraft.world.entity.Entity vehicle, net.minecraft.world.phys.AABB oldBody, double x, double y, double z,
            Operation<Boolean> original) {
        var movement = new net.minecraft.world.phys.Vec3(x - vehicle.getX(), y - vehicle.getY(), z - vehicle.getZ());
        return !net.methanium.veiled.server.spatial.VehicleBoundaryCollision.accepts(vehicle, movement)
            || original.call(listener, level, vehicle, oldBody, x, y, z);
    }

    @Inject(method = "handlePlayerPositionChange", at = @At("RETURN"))
    private void veiled$acceptedMovement(double x, double y, double z, float yRot, float xRot, boolean onGround,
            boolean horizontalCollision, CallbackInfo callback) {
        ServerBoundaryCollision.accepted(player);
    }
}

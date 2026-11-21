package net.methanium.veiled.mixin.movement;

import net.methanium.veiled.server.spatial.ServerBoundaryCollision;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Boundary contact joins vanilla's candidate evaluation, so move() derives collision flags from the final candidate.
@Mixin(Entity.class)
abstract class BoundaryCollisionMixin {
    @Inject(method = "collide", at = @At("RETURN"), cancellable = true)
    private void veiled$boundaryCollision(Vec3 movement, CallbackInfoReturnable<Vec3> callback) {
        var entity = (Entity) (Object) this;
        var original = callback.getReturnValue();
        var candidate = original;
        if (entity instanceof ServerPlayer player)
            candidate = ServerBoundaryCollision.constrain(player, movement, candidate);
        if (entity.isVehicle() && !net.methanium.veiled.server.spatial.VehicleBoundaryCollision.accepts(entity, candidate))
            candidate = Vec3.ZERO;
        // Setting a return value cancels later handlers, so only replace a changed candidate
        if (candidate != original) callback.setReturnValue(candidate);
    }
}

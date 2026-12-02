package net.methanium.veiled.mixin.client.movement;

import net.methanium.veiled.client.boundary.ClientBoundaryCollision;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Mirrors the server's candidate evaluation for the local player, so known walls need no server round trip.
@Mixin(Entity.class)
abstract class ClientBoundaryCollisionMixin {
    @Inject(method = "collide", at = @At("RETURN"), cancellable = true)
    private void veiled$predictBoundaryCollision(Vec3 movement, CallbackInfoReturnable<Vec3> callback) {
        if (!((Object) this instanceof LocalPlayer player)) return;
        var original = callback.getReturnValue();
        var candidate = ClientBoundaryCollision.constrain(player, movement, original);
        // Setting a return value cancels later handlers, so only replace a changed candidate
        if (candidate != original) callback.setReturnValue(candidate);
    }
}

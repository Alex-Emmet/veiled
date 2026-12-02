package net.methanium.veiled.mixin.client.presentation;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.Predicate;
import net.methanium.veiled.block.MountedDeviceEntity;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LocalPlayer.class)
abstract class WedgePickingMixin {
    @WrapOperation(method = "pick", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/entity/projectile/ProjectileUtil;getEntityHitResult(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;D)Lnet/minecraft/world/phys/EntityHitResult;"))
    private static EntityHitResult veiled$pickWedge(Entity camera, Vec3 start, Vec3 end, AABB search,
            Predicate<Entity> canPick, double distanceSquared, Operation<EntityHitResult> original) {
        var best = original.call(camera, start, end, search, canPick, distanceSquared);
        if (best == null || !(best.getEntity() instanceof MountedDeviceEntity picked) || !picked.isWedge()) return best;

        best = original.call(camera, start, end, search, canPick.and(entity ->
            !(entity instanceof MountedDeviceEntity device && device.isWedge())), distanceSquared);
        double limit = best == null ? distanceSquared : start.distanceToSqr(best.getLocation());
        for (var wedge : camera.level().getEntitiesOfClass(MountedDeviceEntity.class, search,
                entity -> entity.isWedge() && canPick.test(entity))) {
            var hit = wedge.clipModel(start, end).orElse(null);
            if (hit == null) continue;

            double distance = start.distanceToSqr(hit);
            if (distance >= limit) continue;

            best = new EntityHitResult(wedge, hit);
            limit = distance;
        }
        return best;
    }
}

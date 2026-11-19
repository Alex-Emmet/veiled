package net.methanium.veiled.mixin.observer;

import net.methanium.veiled.server.observer.*;

import net.methanium.veiled.server.observer.ObserverPortalCollisionPolicy;
import net.methanium.veiled.server.observer.ObserverInteractionPolicy;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class ObserverPortalCollisionMixin {
    @Inject(method = "getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
        at = @At("RETURN"), cancellable = true)
    private void veiled$observerPortal(BlockGetter level, BlockPos pos, CollisionContext context, CallbackInfoReturnable<VoxelShape> callback) {
        if (!(context instanceof EntityCollisionContext collision) || !(collision.getEntity() instanceof ServerPlayer player)) return;
        var manager = ServerRuntime.find(player.level().getServer());
        if (manager != null && manager.isActiveMatchLevel(player.level()) && ObserverInteractionPolicy.ordinary(player)
                && ObserverPortalCollisionPolicy.isPassablePortal((BlockState) (Object) this)
                && ObserverPortalCollisionPolicy.mayPhase(player, pos, callback.getReturnValue())) callback.setReturnValue(Shapes.empty());
    }
}

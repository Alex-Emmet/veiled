package net.methanium.veiled.mixin;

import net.methanium.veiled.map.EditorWorldMutationTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
public abstract class LevelMixin {
    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At("HEAD"), cancellable = true)
    private void veiled$protectSnapshot(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> ci) {
        if ((Object) this instanceof ServerLevel level && EditorWorldMutationTracker.protectedForSave(level)) ci.setReturnValue(false);
        else if ((Object) this instanceof ServerLevel level) {
            var owner = net.methanium.veiled.server.ServerRuntime.find(level.getServer());
            if (owner != null && owner.isLobbyLevel(level) && !owner.permitsLobbyChange(level, pos, state)) {
                ci.setReturnValue(false);
                return;
            }
            if (!net.methanium.veiled.acoustic.access.MatchPortalStateController.permitsChange(level, pos, state)) {
                ci.setReturnValue(false);
                return;
            }
            var current = level.getBlockState(pos);
            var impact = net.methanium.veiled.acoustic.AcousticMutationImpact.classify(current, state);
            if (impact != net.methanium.veiled.acoustic.AcousticMutationImpact.Impact.NONE) {
                net.methanium.veiled.acoustic.AcousticRuntime.blockChanging(level, pos);
                boolean managed = owner != null && (owner.isActiveMatchLevel(level) || owner.isLobbyLevel(level));
                boolean maintainedPortal = impact == net.methanium.veiled.acoustic.AcousticMutationImpact.Impact.PORTAL_STATE
                    && net.methanium.veiled.server.ObserverMaintenancePolicy.authorizedActor(level) != null;
                if (managed && (impact == net.methanium.veiled.acoustic.AcousticMutationImpact.Impact.GEOMETRY || maintainedPortal))
                    net.methanium.veiled.acoustic.AcousticRuntime.geometryChanging(level, pos);
            }
        }
    }

    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("RETURN"))
    private void veiled$trackEditorWrite(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> ci) {
        if (ci.getReturnValueZ() && (Object) this instanceof ServerLevel level) EditorWorldMutationTracker.changed(level, pos);
        if (ci.getReturnValueZ() && (Object) this instanceof ServerLevel level) {
            var actor = net.methanium.veiled.server.ObserverMaintenancePolicy.authorizedActor(level);
            var manager = net.methanium.veiled.server.ServerRuntime.find(level.getServer());
            if (actor != null && manager != null && manager.session() != null) {
                net.methanium.veiled.acoustic.access.MatchPortalStateController.administrativeChange(level, pos);
                manager.session().audit("observer_world_change", actor.getUUID() + ":" + pos.toShortString() + ":" + state);
            }
        }
    }
}

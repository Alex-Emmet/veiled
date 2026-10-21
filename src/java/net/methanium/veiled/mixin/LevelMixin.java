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
            if (!net.methanium.veiled.acoustic.access.MatchPortalStateController.permitsChange(level, pos, state)) {
                ci.setReturnValue(false);
                return;
            }
            net.methanium.veiled.acoustic.AcousticRuntime.blockChanging(level, pos);
        }
    }

    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("RETURN"))
    private void veiled$trackEditorWrite(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> ci) {
        if (ci.getReturnValueZ() && (Object) this instanceof ServerLevel level) EditorWorldMutationTracker.changed(level, pos);
    }
}

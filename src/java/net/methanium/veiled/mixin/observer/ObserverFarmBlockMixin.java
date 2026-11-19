package net.methanium.veiled.mixin.observer;

import net.methanium.veiled.server.observer.*;

import net.methanium.veiled.server.observer.ObserverInteractionPolicy;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FarmlandBlock.class)
public abstract class ObserverFarmBlockMixin {
    @Inject(method = "fallOn", at = @At("HEAD"), cancellable = true)
    private void veiled$noObserverTrampling(Level level, BlockState state, BlockPos pos, Entity entity,
            double distance, CallbackInfo callback) {
        if (ObserverInteractionPolicy.ordinary(entity)) callback.cancel();
    }
}

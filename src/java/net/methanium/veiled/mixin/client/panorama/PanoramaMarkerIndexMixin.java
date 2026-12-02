package net.methanium.veiled.mixin.client.panorama;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
public abstract class PanoramaMarkerIndexMixin {
    @Inject(method="setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",at=@At("RETURN"))
    private void veiled$markerChanged(BlockPos pos,BlockState state,int flags,int limit,CallbackInfoReturnable<Boolean> ci){
        if(ci.getReturnValueZ() && (Object)this instanceof ClientLevel level)net.methanium.veiled.client.panorama.RoomBorderMarkers.changed(level,pos,state);
    }
}

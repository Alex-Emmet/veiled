package net.methanium.veiled.mixin.client;

import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.methanium.veiled.client.voice.VeiledSpatialVoice;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
public abstract class ClientBlockGeometryMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void veiled$clientGeometryChanged(BlockPos pos, BlockState state, int flags,
                                            CallbackInfoReturnable<BlockState> ci) {
        if (ci.getReturnValue() != null && !ci.getReturnValue().equals(state)
                && ((LevelChunk) (Object) this).getLevel() instanceof ClientLevel level) {
            ClientNavigationService.geometryChanged(level, pos);
            VeiledSpatialVoice.geometryChanged(level, pos);
        }
    }
}

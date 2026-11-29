package net.methanium.veiled.mixin.client.temporal;

import java.util.Deque;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ChangeKind;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingWork;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class ClientLightingRevisionMixin implements ClientLightingWork {
    @Shadow @Final private Deque<Runnable> lightUpdateQueue;

    @Override
    public boolean veiled$hasPendingLightWork() {
        return !lightUpdateQueue.isEmpty() || ((ClientLevel) (Object) this).getChunkSource().getLightEngine().hasLightWork();
    }

    @Inject(method = "pollLightUpdates", at = @At("HEAD"))
    private void veiled$trackLightEngineWork(CallbackInfo callback) {
        if ((Object) this == Minecraft.getInstance().level && !lightUpdateQueue.isEmpty()) {
            ClientTemporalFrame.invalidateLighting();
        }
    }

    @Inject(method = "setBlocksDirty", at = @At("HEAD"))
    private void veiled$trackLightingChange(BlockPos pos, BlockState previous, BlockState state, CallbackInfo callback) {
        if (previous == state) return;

        int previousEmission = previous.getLightEmission();
        int nextEmission = state.getLightEmission();
        ChangeKind kind;
        if (previous.propagatesSkylightDown() != state.propagatesSkylightDown()) {
            kind = ChangeKind.SKY_TRANSPORT;
        } else if (previous.canOcclude() != state.canOcclude() || previous.isAir() != state.isAir()
                || !previous.getOptionalValue(BlockStateProperties.OPEN).equals(state.getOptionalValue(BlockStateProperties.OPEN))) {
            kind = ChangeKind.OPTICAL_TOPOLOGY;
        } else if (previousEmission != nextEmission) {
            kind = previous.getBlock() == state.getBlock() ? ChangeKind.EMISSION : ChangeKind.UNKNOWN;
        } else {
            kind = ChangeKind.UNKNOWN;
        }
        ClientTemporalFrame.trackLightingChange((ClientLevel) (Object) this, pos.asLong(), previousEmission, nextEmission, kind);
    }
}

package net.methanium.veiled.mixin.client.temporal;

import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ChangeKind;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ReactiveRegion;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingWork;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class ClientLightingRevisionMixin implements ClientLightingWork {
    @Shadow @Final private Deque<Runnable> lightUpdateQueue;

    @Unique private final Map<Long, ReactiveRegion> veiled$scoped = new LinkedHashMap<>();
    @Unique private long veiled$transportSequence;
    @Unique private ReactiveRegion veiled$completed;

    @Override
    public boolean veiled$enqueueScopedLight(Runnable update, ReactiveRegion region) {
        if (veiled$scoped.size() >= 128) return false;
        long token = ++veiled$transportSequence;
        veiled$scoped.put(token, region);
        ((ClientLevel) (Object) this).queueLightUpdate(() -> {
            try {
                update.run();
            } finally {
                veiled$scoped.remove(token);
                veiled$completed = region.union(veiled$completed);
            }
        });
        return true;
    }

    @Override
    public Snapshot veiled$snapshotLightWork() {
        var level = (ClientLevel) (Object) this;
        boolean unscoped = lightUpdateQueue.size() > veiled$scoped.size() || level.getChunkSource().getLightEngine().hasLightWork();
        var region = veiled$completed;
        for (var pending : veiled$scoped.values()) region = pending.union(region);
        veiled$completed = null;
        return new Snapshot(unscoped, region);
    }

    @Inject(method = "pollLightUpdates", at = @At("HEAD"))
    private void veiled$trackLightEngineWork(CallbackInfo callback) {
        if ((Object) this == Minecraft.getInstance().level && lightUpdateQueue.size() > veiled$scoped.size()) {
            ClientTemporalFrame.invalidateLighting();
        }
    }

    @Inject(method = "setBlocksDirty", at = @At("HEAD"))
    private void veiled$trackLightingChange(BlockPos pos, BlockState previous, BlockState state, CallbackInfo callback) {
        if (previous == state) return;

        IrisOpticalScene.invalidateCell((ClientLevel) (Object) this, pos);
        int previousEmission = previous.getLightEmission();
        int nextEmission = state.getLightEmission();
        ChangeKind kind;
        if (previousEmission != nextEmission && veiled$lightOnly(previous, state)) {
            kind = ChangeKind.EMISSION;
        } else if (previous.propagatesSkylightDown() != state.propagatesSkylightDown()) {
            kind = ChangeKind.SKY_TRANSPORT;
        } else if (previous.canOcclude() != state.canOcclude() || previous.isAir() != state.isAir()
                || !previous.getOptionalValue(BlockStateProperties.OPEN).equals(state.getOptionalValue(BlockStateProperties.OPEN))) {
            kind = ChangeKind.OPTICAL_TOPOLOGY;
        } else {
            kind = ChangeKind.UNKNOWN;
        }
        ClientTemporalFrame.trackLightingChange((ClientLevel) (Object) this, pos.asLong(), previousEmission, nextEmission, kind);
    }

    @Inject(method = "onChunkLoaded", at = @At("HEAD"))
    private void veiled$replaceOpticalChunk(ChunkPos pos, CallbackInfo callback) {
        IrisOpticalScene.invalidateChunk((ClientLevel) (Object) this, pos.x(), pos.z());
    }

    @Inject(method = "unload", at = @At("HEAD"))
    private void veiled$removeOpticalChunk(LevelChunk chunk, CallbackInfo callback) {
        var pos = chunk.getPos();
        IrisOpticalScene.invalidateChunk((ClientLevel) (Object) this, pos.x(), pos.z());
    }

    private static boolean veiled$lightOnly(BlockState previous, BlockState next) {
        if (previous.is(Blocks.LIGHT) || next.is(Blocks.LIGHT)) {
            return veiled$isDryInvisibleLightOrAir(previous) && veiled$isDryInvisibleLightOrAir(next);
        }
        return previous.getBlock() == next.getBlock() && (next.is(Blocks.REDSTONE_LAMP)
            || next.is(Blocks.REDSTONE_ORE) || next.is(Blocks.DEEPSLATE_REDSTONE_ORE));
    }

    private static boolean veiled$isDryInvisibleLightOrAir(BlockState state) {
        return state.isAir() || state.is(Blocks.LIGHT) && !state.getValue(BlockStateProperties.WATERLOGGED);
    }
}

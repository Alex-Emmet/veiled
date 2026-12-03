package net.methanium.veiled.mixin.editor;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.runtime.FrozenChunkRetirement;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChunkMap.class)
abstract class ChunkMapRetirementMixin implements FrozenChunkRetirement {
    @Shadow @Final private ServerLevel level;
    @Shadow @Final private LongSet toDrop;
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> updatingChunkMap;
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> pendingUnloads;
    @Shadow @Final private Queue<Runnable> unloadQueue;
    @Shadow @Final private AtomicInteger activeChunkWrites;
    @Shadow private volatile Long2ObjectLinkedOpenHashMap<ChunkHolder> visibleChunkMap;
    @Shadow private boolean modified;
    @Unique private final AtomicReference<Throwable> veiled$chunkWriteFailure = new AtomicReference<>();

    @Invoker("scheduleUnload")
    abstract void veiled$scheduleUnload(long chunk, ChunkHolder holder);

    @Invoker("save")
    abstract boolean veiled$saveChunk(ChunkAccess chunk);

    @Override
    public ChunkSaves veiled$prepareChunkSaves() {
        // ChunkMap promotes the visible map by replacing it with a clone of its updating map.
        return new ChunkSaves(visibleChunkMap.values().iterator(), activeChunkWrites::get, this::veiled$saveChunk);
    }

    @Override
    public CompletableFuture<Void> veiled$chunkWritesSettled() {
        return ((ChunkMap) (Object) this).synchronize(false).thenRun(this::veiled$requireChunkWritesSucceeded);
    }

    @Override
    public void veiled$requireChunkWritesSucceeded() {
        var failure = veiled$chunkWriteFailure.get();
        if (failure != null) throw new CompletionException(failure);
    }

    @WrapOperation(method = "save", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ChunkMap;write(Lnet/minecraft/world/level/ChunkPos;Ljava/util/function/Supplier;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> veiled$rememberFailedWrite(ChunkMap map, ChunkPos pos, Supplier<CompoundTag> data,
            Operation<CompletableFuture<Void>> write) {
        Supplier<CompoundTag> tracked = () -> {
            try {
                return data.get();
            } catch (RuntimeException | Error failure) {
                veiled$chunkWriteFailure.compareAndSet(null, failure);
                throw failure;
            }
        };
        return write.call(map, pos, tracked).whenComplete((ignored, failure) -> {
            if (failure != null) veiled$chunkWriteFailure.compareAndSet(null, failure);
        });
    }

    @WrapOperation(method = "save", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/MinecraftServer;reportChunkSaveFailure(Ljava/lang/Throwable;Lnet/minecraft/world/level/chunk/storage/RegionStorageInfo;Lnet/minecraft/world/level/ChunkPos;)V"))
    private void veiled$rememberFailedEncoding(MinecraftServer server, Throwable failure, RegionStorageInfo info,
            ChunkPos pos, Operation<Void> report) {
        veiled$chunkWriteFailure.compareAndSet(null, failure);
        report.call(server, failure, info, pos);
    }

    @Override
    public boolean veiled$advanceStorage(WorldWorkBudget budget) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Chunk retirement requires the server thread");
        if (level.noSave() || !budget.tryProbe()) return false;

        // The chunk executor advances distance updates and publishes the visible map without ticking the level.
        level.getChunkSource().pollTask();
        var dropping = toDrop.iterator();
        while (!level.noSave() && dropping.hasNext() && budget.tryAction()) {
            long chunk = dropping.nextLong();
            var holder = updatingChunkMap.remove(chunk);
            dropping.remove();
            if (holder == null) continue;
            pendingUnloads.put(chunk, holder);
            modified = true;
            veiled$scheduleUnload(chunk, holder);
        }
        while (!level.noSave() && activeChunkWrites.get() < 128 && !unloadQueue.isEmpty() && budget.tryAction()) {
            Runnable unload = unloadQueue.poll();
            unload.run();
        }
        return true;
    }

    @Override
    public boolean veiled$columnSettled(long chunk) {
        if (pendingUnloads.containsKey(chunk) || toDrop.contains(chunk)) return false;
        var holder = updatingChunkMap.get(chunk);
        return holder == null ? !visibleChunkMap.containsKey(chunk) : ChunkLevel.isLoaded(holder.getTicketLevel());
    }
}

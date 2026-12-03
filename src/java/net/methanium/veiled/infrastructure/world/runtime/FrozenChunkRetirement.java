package net.methanium.veiled.infrastructure.world.runtime;

import java.util.Iterator;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;

public interface FrozenChunkRetirement {
    boolean veiled$advanceStorage(WorldWorkBudget budget);
    boolean veiled$columnSettled(long chunk);
    ChunkSaves veiled$prepareChunkSaves();

    CompletableFuture<Void> veiled$chunkWritesSettled();
    void veiled$requireChunkWritesSucceeded();

    final class ChunkSaves {
        private final Iterator<ChunkHolder> holders;
        private final IntSupplier activeWrites;
        private final Consumer<ChunkAccess> save;
        private ChunkHolder pending;

        public ChunkSaves(Iterator<ChunkHolder> holders, IntSupplier activeWrites, Consumer<ChunkAccess> save) {
            this.holders = holders;
            this.activeWrites = activeWrites;
            this.save = save;
        }

        boolean advance(WorldWorkBudget budget) {
            while (pending != null || holders.hasNext()) {
                if (pending == null) {
                    if (!budget.tryProbe()) return false;
                    pending = holders.next();
                }
                var holder = pending;
                var chunk = holder.wasAccessibleSinceLastSave() && holder.isReadyForSaving() ? holder.getLatestChunk() : null;
                if ((chunk instanceof LevelChunk || chunk instanceof ImposterProtoChunk) && chunk.isUnsaved()) {
                    if (activeWrites.getAsInt() >= 128 || !budget.tryAction()) return false;
                    save.accept(chunk);
                }
                pending = null;
            }
            return true;
        }
    }

    interface EntityOwner {
        Entities veiled$entityStorage();
    }

    interface Entities {
        void veiled$advanceLoads(WorldWorkBudget budget);
        boolean veiled$entityColumnSettled(long chunk, WorldWorkBudget budget);
    }

}

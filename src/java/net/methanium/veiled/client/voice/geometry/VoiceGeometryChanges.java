package net.methanium.veiled.client.voice.geometry;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;
import net.methanium.veiled.client.performance.WorkSlice;
import net.minecraft.core.BlockPos;

public final class VoiceGeometryChanges {
    private record Chunk(int x, int z) {
        static Chunk containing(BlockPos pos) { return new Chunk(pos.getX() >> 4, pos.getZ() >> 4); }
    }

    private final int maximumCells;
    private final int maximumChunks;
    private final LinkedHashSet<BlockPos> cells = new LinkedHashSet<>();
    private final LinkedHashSet<Chunk> chunks = new LinkedHashSet<>();
    private long generation;
    private boolean overflow;

    public VoiceGeometryChanges(int maximumCells, int maximumChunks) {
        if (maximumCells <= 0 || maximumChunks <= 0) throw new IllegalArgumentException("Dirty limits must be positive");
        this.maximumCells = maximumCells;
        this.maximumChunks = maximumChunks;
    }

    public boolean blockChanged(long worldGeneration, BlockPos changed, Consumer<Set<BlockPos>> classify) {
        if (generation != worldGeneration || overflow) return false;
        Set<BlockPos> added = new LinkedHashSet<>();
        for (BlockPos position : BlockPos.betweenClosed(changed.offset(-1, -1, -1), changed.offset(1, 1, 1))) {
            if (chunks.contains(Chunk.containing(position))) continue;
            var cell = position.immutable();
            if (cells.add(cell)) {
                if (cells.size() > maximumCells) return overflow();
                added.add(cell);
            }
        }
        if (!added.isEmpty()) classify.accept(added);
        return false;
    }

    public boolean chunkChanged(long worldGeneration, int x, int z, Runnable classify) {
        var chunk = new Chunk(x, z);
        if (generation != worldGeneration || overflow || !chunks.add(chunk)) return false;
        if (chunks.size() > maximumChunks) return overflow();
        cells.removeIf(pos -> Chunk.containing(pos).equals(chunk));
        classify.run();
        return false;
    }

    private boolean overflow() {
        cells.clear();
        chunks.clear();
        overflow = true;
        return true;
    }

    public boolean drain(WorkSlice slice, VoiceGeometryCache cache) {
        if (overflow && slice.tryAcquire()) {
            cache.clear();
            overflow = false;
        }
        while (!chunks.isEmpty() && slice.tryAcquire()) {
            var chunk = chunks.removeFirst();
            cache.invalidateChunk(chunk.x(), chunk.z());
        }
        while (!cells.isEmpty() && slice.tryAcquire()) cache.remove(cells.removeFirst());
        return !overflow && chunks.isEmpty() && cells.isEmpty();
    }

    public void reset(long worldGeneration) {
        cells.clear();
        chunks.clear();
        overflow = false;
        generation = worldGeneration;
    }
}

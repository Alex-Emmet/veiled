package net.methanium.veiled.client.voice.geometry;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.minecraft.core.BlockPos;

/** Client-thread-owned geometry, indexed by chunk and ordered by recency. */
public final class VoiceGeometryCache {
    private record Chunk(int x, int z) {}
    private final int maximumCells;
    private final LinkedHashMap<BlockPos, VoiceSceneCapture.CachedCell> cells = new LinkedHashMap<>(16, .75f, true);
    private final Map<Chunk, Set<BlockPos>> chunks = new HashMap<>();

    public VoiceGeometryCache(int maximumCells) {
        if (maximumCells <= 0) throw new IllegalArgumentException("maximumCells");
        this.maximumCells = maximumCells;
    }

    public VoiceSceneCapture.CachedCell get(BlockPos position) { return cells.get(position); }

    public void put(BlockPos position, VoiceSceneCapture.CachedCell cell) {
        var key = position.immutable();
        if (cells.put(key, java.util.Objects.requireNonNull(cell)) == null)
            chunks.computeIfAbsent(chunk(key), ignored -> new HashSet<>()).add(key);
        while (cells.size() > maximumCells) unlink(cells.pollFirstEntry().getKey());
    }

    public void remove(BlockPos position) {
        if (cells.remove(position) != null) unlink(position);
    }

    public int invalidateChunk(int x, int z) {
        long started = ClientDiagnostics.start();
        var positions = chunks.remove(new Chunk(x, z));
        int count = positions == null ? 0 : positions.size();
        try {
            if (positions != null) positions.forEach(cells::remove);
            return count;
        } finally {
            ClientDiagnostics.finish(DiagnosticStage.VOICE_CHUNK_INVALIDATION, started, count);
        }
    }

    public void clear() { cells.clear(); chunks.clear(); }

    private void unlink(BlockPos position) {
        var key = chunk(position);
        var positions = chunks.get(key);
        positions.remove(position);
        if (positions.isEmpty()) chunks.remove(key);
    }

    private static Chunk chunk(BlockPos position) { return new Chunk(position.getX() >> 4, position.getZ() >> 4); }
}

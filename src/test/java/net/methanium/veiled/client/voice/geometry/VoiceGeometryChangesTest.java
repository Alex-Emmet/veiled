package net.methanium.veiled.client.voice.geometry;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.client.performance.WorkSlice;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VoiceGeometryChangesTest {
    @Test void coalescesNeighborCellsAndLetsChunkEvictionSubsumeThem() {
        var changes = new VoiceGeometryChanges(27, 1);
        var cache = new VoiceGeometryCache(32);
        var cell = new VoiceSceneCapture.CachedCell(List.of(), null);
        var source = new BlockPos(8, 0, 8);
        var neighbor = source.offset(1, 1, 1);
        var unrelated = new BlockPos(20, 0, 8);
        cache.put(source, cell);
        cache.put(neighbor, cell);
        cache.put(unrelated, cell);

        assertFalse(changes.blockChanged(0, source, cells -> {
            assertEquals(27, cells.size());
            assertTrue(cells.contains(neighbor));
        }));
        changes.blockChanged(0, source, ignored -> fail("Duplicate cells were classified again"));
        var chunks = new AtomicInteger();
        changes.chunkChanged(0, 0, 0, chunks::incrementAndGet);
        changes.chunkChanged(0, 0, 0, () -> fail("Duplicate chunk was classified again"));
        assertEquals(1, chunks.get());
        assertTrue(changes.drain(new WorkSlice(1, 1, () -> 0), cache));
        assertNull(cache.get(source));
        assertNull(cache.get(neighbor));
        assertSame(cell, cache.get(unrelated));
    }

    @Test void overflowClearsTheCacheAndOldWorldEventsCannotDirtyItsReplacement() {
        var changes = new VoiceGeometryChanges(1, 1);
        var cache = new VoiceGeometryCache(4);
        var cell = new VoiceSceneCapture.CachedCell(List.of(), null);
        var position = new BlockPos(8, 0, 8);
        cache.put(position, cell);
        assertTrue(changes.blockChanged(0, position, ignored -> fail("Overflow should fence the entire world")));
        assertTrue(changes.drain(new WorkSlice(1, 1, () -> 0), cache));
        assertNull(cache.get(position));

        changes.reset(1);
        cache.put(position, cell);
        assertFalse(changes.blockChanged(0, position, ignored -> fail("Old world event was classified")));
        assertTrue(changes.drain(new WorkSlice(1, 1, () -> 0), cache));
        assertSame(cell, cache.get(position));
    }
}

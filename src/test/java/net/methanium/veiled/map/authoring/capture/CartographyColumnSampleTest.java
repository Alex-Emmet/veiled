package net.methanium.veiled.map.authoring.capture;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import org.junit.jupiter.api.Test;

class CartographyColumnSampleTest {
    @Test
    void resumesBothColumnWalksWithExactlyOneProbePerSlice() {
        var terrain = new Columns();
        var sample = new CartographyBlockColorSampler.ColumnSample(terrain, 4, 8, 99);
        var order = List.of("top 8", "8/5", "8/4", "8/3", "top 7", "7/5", "7/4", "7/3", "7/2");
        assertThrows(IllegalStateException.class, sample::color);

        for (int i = 0; i < order.size(); i++) {
            assertEquals(i == order.size() - 1, sample.advance(budget()));
            assertEquals(order.subList(0, i + 1), terrain.probes);
        }

        assertEquals(0xFF705947, sample.color());
        assertTrue(sample.advance(budget()));
        assertEquals(order, terrain.probes);
    }

    @Test
    void abandoningANorthColumnStopsItsWorkAndTheNextSampleStartsFresh() {
        var terrain = new Columns();
        var discarded = new CartographyBlockColorSampler.ColumnSample(terrain, 4, 8, 99);
        for (int i = 0; i < 6; i++) assertFalse(discarded.advance(budget()));
        var next = new CartographyBlockColorSampler.ColumnSample(terrain, 11, 8, 99);
        assertFalse(next.advance(budget()));
        assertEquals(List.of("top 8", "8/5", "8/4", "8/3", "top 7", "7/5", "top 8"), terrain.probes);
    }

    @Test
    void newlyReadyNorthChunkInvalidatesAnEarlierProbeInTheSameSlicedSweep() {
        var readiness = new AtomicLong();
        var current = new HashMap<Long, Object>();
        current.put(2L, new Object());
        var chunks = new CartographyBlockColorSampler.ChunkReads<>(current::get, readiness::get);
        assertNull(chunks.observe(1));
        assertNotNull(chunks.observe(2));
        assertFalse(chunks.validate(budget()));

        current.put(1L, new Object());
        readiness.incrementAndGet();
        assertThrows(VeiledOperationException.class, () -> chunks.validate(budget()));
    }

    @Test
    void unrelatedReadinessChangesRestartWithoutInvalidatingTheCapture() {
        var revision = new AtomicLong();
        var readyChunk = new Object();
        var chunks = new CartographyBlockColorSampler.ChunkReads<>(id -> id == 1 ? null : readyChunk, revision::get);
        chunks.observe(1);
        chunks.observe(2);
        assertFalse(chunks.validate(budget()));
        revision.incrementAndGet();
        assertFalse(chunks.validate(budget()));
        assertTrue(chunks.validate(budget()));
    }

    private static WorldWorkBudget budget() { return new WorldWorkBudget(() -> 0L, 1, 1, 1); }

    private static final class Columns implements CartographyBlockColorSampler.Columns {
        final List<String> probes = new ArrayList<>();
        @Override public int minY() { return 0; }

        @Override
        public Integer top(int x, int z) {
            probes.add("top " + z);
            return 5;
        }

        @Override
        public int color(int x, int y, int z) {
            probes.add(z + "/" + y);
            return y == (z == 8 ? 3 : 2) ? 0x645040 : -1;
        }
    }
}

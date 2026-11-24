package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.compilation.DirtySectionTracker;
import net.methanium.veiled.infrastructure.acoustic.compilation.GeometryRevision;
import net.methanium.veiled.infrastructure.acoustic.compilation.SectionSnapshotCache;

import java.util.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.chunk.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SectionSnapshotCacheTest {
    @Test void largeCapturesRetainReusableSubsetAndBoundsPreventReuse() {
        AcousticClassifierTest.loadActualClassificationTags();
        var snapshot = new AcousticSectionSnapshot(new PalettedContainer<>(Blocks.AIR.defaultBlockState(),
            Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY)));
        var captured = new TreeMap<Long, AcousticSectionSnapshot>();
        for (long i = 0; i < 1500; i++) captured.put(i, snapshot);
        var cache = new SectionSnapshotCache(8);
        var revision = new GeometryRevision(new CircularPlayArea(0, 0, 100), new VerticalPlayBounds(0, 100), 1);
        var dirty = new DirtySectionTracker(); dirty.markCapturedRevision();
        var first = cache.beginCapture(revision);
        captured.forEach(first::retain);
        assertTrue(first.install());
        assertEquals(8, cache.retainedSections());
        assertEquals(8, cache.reusable(revision, dirty).size());
        assertSame(snapshot, cache.reusable(revision, dirty).get(0L));
        captured.remove(1L);
        var second = cache.beginCapture(revision);
        captured.forEach(second::retain);
        assertTrue(second.install());
        assertEquals(8, cache.retainedSections());
        assertFalse(cache.reusable(revision, dirty).containsKey(1L));
        dirty.invalidateAll(); assertTrue(cache.reusable(revision, dirty).isEmpty());
        dirty.markCapturedRevision();
        assertTrue(cache.reusable(new GeometryRevision(revision.area(), new VerticalPlayBounds(0, 101), 2), dirty).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new SectionSnapshotCache(0));
    }
}

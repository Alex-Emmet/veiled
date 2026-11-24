package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionPlan;
import net.methanium.veiled.infrastructure.acoustic.compilation.DirtySectionTracker;

import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AcousticSectionPlanTest {
    @Test void sparsePlanCoversCircleAtNegativeCoordinatesAndExcludesCorners() {
        var area = new CircularPlayArea(-32, -17, 40);
        var grid = new AcousticGrid(-72, 8, -17, 19, -57, 23);
        var cursor = new AcousticSectionPlan.Cursor(AcousticBounds.from(grid), area);
        var ordered = new java.util.ArrayList<AcousticSectionPlan.Key>();
        while (!cursor.complete()) {
            var key = cursor.advance();
            if (key != null) ordered.add(key);
        }
        var reference = new java.util.ArrayList<AcousticSectionPlan.Key>();
        for (int x = -5; x <= 0; x++) {
            for (int z = -4; z <= 1; z++) {
                if (!area.intersectsChunk(x, z)) continue;
                for (int y = -2; y <= 1; y++) reference.add(new AcousticSectionPlan.Key(x, y, z));
            }
        }
        assertEquals(reference, ordered);
        assertEquals(cursor.totalSections(), cursor.processed());
        var plan = new java.util.HashSet<>(ordered);
        assertFalse(plan.contains(new AcousticSectionPlan.Key(-5, 0, -4)));
        for (int i = 0; i < grid.cellCount(); i++) {
            int x = grid.xAt(i), y = grid.yAt(i), z = grid.zAt(i);
            if (area.contains(x, z)) assertTrue(plan.contains(new AcousticSectionPlan.Key(x >> 4, y >> 4, z >> 4)));
        }
    }

    @Test void dirtySectionsIncludeNeighborGeometryAndUnknownWritesInvalidateReuse() {
        var dirty = new DirtySectionTracker();
        assertTrue(dirty.allDirty());
        dirty.markCapturedRevision();
        dirty.blockChanged(new net.minecraft.core.BlockPos(-1, -1, -1));
        assertEquals(27, dirty.dirtySections().size());
        assertTrue(dirty.dirtySections().contains(net.minecraft.core.SectionPos.asLong(0, 0, 0)));
        dirty.invalidateAll();
        assertTrue(dirty.allDirty());
    }
}

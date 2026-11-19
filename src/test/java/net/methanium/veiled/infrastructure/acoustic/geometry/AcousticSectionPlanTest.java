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
        var plan = new java.util.HashSet<>(AcousticSectionPlan.create(grid, area));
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

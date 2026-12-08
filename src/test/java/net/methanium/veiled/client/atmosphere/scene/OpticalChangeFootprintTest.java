package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.SeedChanges;
import net.minecraft.core.SectionPos;
import org.junit.jupiter.api.Test;

final class OpticalChangeFootprintTest {
    @Test
    void overflowKeepsConservativeBoundsForEveryChangedSection() {
        var footprint = new OpticalChangeFootprint();
        int capacity = OpticalChangeFootprint.CAPACITY;
        for (int x = -capacity; x <= 0; x++) {
            long section = SectionPos.asLong(x, 1, -1);
            footprint.add(section);
            footprint.add(section);
        }

        var snapshot = footprint.publish();
        assertEquals(-1, snapshot.size());
        assertEquals(new SeedChanges(-16 * capacity, 16, -16, 15, 31, -1), snapshot.bounds());

        var empty = footprint.publish();
        assertEquals(0, empty.size());
        assertNull(empty.bounds());
        assertEquals(-1, snapshot.size());
    }

    @Test
    void invalidationCannotBeReplacedByALaterBoundedChange() {
        var footprint = new OpticalChangeFootprint();
        footprint.invalidate();
        footprint.addBounds(new SeedChanges(-32, 0, 0, 0, 16, 31));
        footprint.add(SectionPos.asLong(-1, 0, 0));

        var snapshot = footprint.publish();
        assertEquals(-1, snapshot.size());
        assertNull(snapshot.bounds());
    }
}

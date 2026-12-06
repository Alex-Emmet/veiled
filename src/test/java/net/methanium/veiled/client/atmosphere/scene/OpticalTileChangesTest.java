package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.methanium.veiled.client.atmosphere.RendererContract;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import org.junit.jupiter.api.Test;

final class OpticalTileChangesTest {
    @Test
    void lightLayersCoalesceWithoutInvalidatingGeometryOrLosingNewNotifications() {
        var changes = new OpticalTileChanges();
        long section = SectionPos.asLong(0, -1, 0);
        var geometry = changes.claim(null, 2, section, 1);
        changes.lightChanged(section, LightLayer.BLOCK);
        var first = changes.lightRevision(section);
        changes.lightChanged(section, LightLayer.BLOCK);
        changes.lightChanged(section, LightLayer.SKY);

        assertTrue(changes.current(geometry, null, 2));
        assertEquals(2, changes.lightRevision(section).block());
        assertEquals(1, changes.lightRevision(section).sky());
        changes.lightsPublished(section, first);
        assertEquals(section, changes.nextLightUpdate());
        changes.lightsPublished(section, changes.lightRevision(section));
        assertFalse(changes.hasLightUpdates());
    }

    @Test
    void reassigningASlotRejectsThePriorGeometryAndLightSnapshot() {
        var changes = new OpticalTileChanges();
        long first = SectionPos.asLong(-1, 0, 0);
        long next = SectionPos.asLong(2, 0, 0);
        long slot = 4;
        var geometry = changes.claim(null, 1, first, slot);
        changes.lightChanged(first, LightLayer.SKY);
        changes.forget(first, slot);
        var replacement = changes.claim(null, 1, next, slot);

        assertFalse(changes.current(geometry, null, 1));
        assertFalse(changes.current(replacement, null, 2));
        assertTrue(changes.current(replacement, null, 1));
        assertFalse(changes.hasLightUpdates());
        assertEquals(0, changes.lightRevision(next).sky());
    }

    @Test
    void packingOneLightLayerPreservesEveryOtherBit() {
        int blockShift = RendererContract.SCENE_BLOCK_LIGHT_SHIFT;
        int skyShift = RendererContract.SCENE_SKY_LIGHT_SHIFT;
        int geometry = 0xda20581b & ~((15 << blockShift) | (15 << skyShift));
        int withBlock = OpticalTerrainTile.replaceLightLevel(geometry | (13 << skyShift), blockShift, 6);
        int withSky = OpticalTerrainTile.replaceLightLevel(withBlock, skyShift, 3);

        assertEquals(geometry | (6 << blockShift) | (13 << skyShift), withBlock);
        assertEquals(geometry | (6 << blockShift) | (3 << skyShift), withSky);
    }

    @Test
    void dirtySectionsCoalesceAndOverflowKeepsConservativeBounds() {
        var footprint = new OpticalChangeFootprint();
        long section = SectionPos.asLong(-3, 0, 4);
        footprint.add(section);
        footprint.add(section);
        var exact = footprint.publish();
        assertEquals(1, exact.size());
        assertEquals(-3, exact.section(0).x);
        assertEquals(-48, exact.bounds().minX());

        for (int x = -1; x < OpticalChangeFootprint.CAPACITY; x++) {
            footprint.add(SectionPos.asLong(x, 0, 0));
        }
        var overflow = footprint.publish();
        assertEquals(-1, overflow.size());
        assertEquals(-16, overflow.bounds().minX());
        assertEquals(OpticalChangeFootprint.CAPACITY * 16 - 1, overflow.bounds().maxX());

        footprint.invalidate();
        footprint.add(section);
        var invalidated = footprint.publish();
        assertEquals(-1, invalidated.size());
        assertNull(invalidated.bounds());
        assertEquals(0, footprint.publish().size());
    }
}

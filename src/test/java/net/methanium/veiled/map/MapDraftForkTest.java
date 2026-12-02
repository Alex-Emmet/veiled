package net.methanium.veiled.map;

import net.methanium.veiled.map.fixtures.MapFixtures;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.MapDefinition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

class MapDraftForkTest {
    @Test
    void forkCopiesPositionsButOwnsANewTemplateAndRevision() {
        MapDefinition source = MapFixtures.map("original", 7);
        MapDraft draft = MapDraft.fork("copy", source);

        assertEquals(source.playArea(), draft.playArea());
        assertEquals(source.daySpawn(), draft.daySpawn());
        assertEquals(source.playerSlots(), draft.playerSlots());
        assertEquals(source.executionPositions(), draft.executionPositions());
        assertEquals("copy", draft.worldTemplateId());
        assertNotEquals(source.worldTemplateId(), draft.worldTemplateId());
        assertEquals(0, draft.build().revision());
    }
}

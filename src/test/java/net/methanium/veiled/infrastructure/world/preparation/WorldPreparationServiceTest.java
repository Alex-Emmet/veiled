package net.methanium.veiled.infrastructure.world.preparation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.world.level.ChunkPos;

class WorldPreparationServiceTest {
    @Test
    void matchPreparationIncludesOnlyChunksIntersectingPlayArea() {
        MapDefinition map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test",
            new CircularPlayArea(0, 0, 20), new PositionRegion(0, 64, 0, 0, 0, 1), List.of(), List.of(),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1);

        var chunks = new WorldPreparationService().matchChunks(map);

        for (int x = -2; x <= 1; x++) {
            for (int z = -2; z <= 1; z++) org.junit.jupiter.api.Assertions.assertEquals(
                WorldPreparationService.chunkIntersects(map.playArea(), x, z), chunks.contains(ChunkPos.pack(x, z)));
        }
        assertFalse(chunks.contains(ChunkPos.pack(2, 2)));
    }

    @Test
    void matchPreparationIncludesLandmarksOutsideMalformedPlayArea() {
        MapDefinition map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test",
            new CircularPlayArea(0, 0, 1), new PositionRegion(-33, 64, -33, 0, 0, 1), List.of(), List.of(),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1);

        assertTrue(new WorldPreparationService().matchChunks(map).contains(ChunkPos.pack(-3, -3)));
    }

    @Test
    void aLargeMapDeliversInitialChunksWithoutScanningItsCoverage() throws Exception {
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "large", "Large", "large",
            new CircularPlayArea(0, 0, 10_000_000), new PositionRegion(-33, 64, -33, 0, 0, 1),
            List.of(), List.of(), net.methanium.veiled.config.model.GameConfigs.standard(), 1);
        var identity = new ChunkPlanIdentity("large-runtime", 1);
        var cancellation = new net.methanium.veiled.infrastructure.world.storage.IoCancellation();
        try (var reader = new WorldPreparationService().planMatchChunks(map).reader(identity)) {
            var page = reader.next(1, 1, cancellation);
            org.junit.jupiter.api.Assertions.assertEquals(1, page.examinedCandidates());
            org.junit.jupiter.api.Assertions.assertEquals(List.of(new PlannedChunk(ChunkPos.pack(-3, -3),
                ChunkPriority.INITIAL)), page.entries());
            org.junit.jupiter.api.Assertions.assertEquals(PlanAvailability.PAGE, page.availability());
            cancellation.request();
            org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.CancellationException.class,
                () -> reader.next(1, 1, cancellation));
        }
    }
}

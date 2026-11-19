package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

class WorldPreparationCoverageTest {
    @Test void circularAreaOmitsSquareCornersAndIncludesEdgesAndAllMarkers() {
        var area = new CircularPlayArea(0, 0, 64);
        assertFalse(WorldPreparationService.chunkIntersects(area, 4, 4));
        assertTrue(WorldPreparationService.chunkIntersects(area, 4, 0));
        var house = new PositionRegion(1600, 64, 0, 0, 0, 1);
        var seat = new PositionRegion(0, 64, 1600, 0, 0, 1);
        var execution = new PositionRegion(-1600, 64, 0, 0, 0, 1);
        var meeting = new PositionRegion(0, 64, -1600, 0, 0, 1);
        var spawn = new PositionRegion(3200, 64, 0, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test", area, spawn,
            List.of(new PlayerSlot(house, seat)), List.of(execution), net.methanium.veiled.config.model.GameConfigs.standard(), 1, meeting);
        var required = new WorldPreparationService().matchChunks(map);
        assertFalse(required.contains(ChunkPos.pack(4, 4)));
        for (long chunk : new long[]{ChunkPos.pack(4, 0), ChunkPos.pack(100, 0), ChunkPos.pack(0, 100),
                ChunkPos.pack(-100, 0), ChunkPos.pack(0, -100), ChunkPos.pack(200, 0)}) assertTrue(required.contains(chunk));
    }
}

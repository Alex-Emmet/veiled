package net.methanium.veiled.world;

import static org.junit.jupiter.api.Assertions.*;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.map.*;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

class WorldPreparationCoverageTest {
    @Test void greedyTicketsCoverEveryRequiredChunkIncludingIsolatedLandmarks() {
        Set<Long> required = new HashSet<>();
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) required.add(ChunkPos.pack(x, z));
        required.add(ChunkPos.pack(100, -100));
        var centers = WorldPreparationService.ticketCenters(required, 2);
        for (long chunk : required) assertTrue(centers.stream().anyMatch(center ->
            Math.abs(ChunkPos.getX(chunk) - ChunkPos.getX(center)) <= 2
                && Math.abs(ChunkPos.getZ(chunk) - ChunkPos.getZ(center)) <= 2));
        assertTrue(centers.size() < required.size());
        assertEquals(centers, WorldPreparationService.ticketCenters(Set.copyOf(required), 2));
        assertTrue(WorldPreparationService.ticketCenters(Set.of(), 2).isEmpty());
    }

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
            List.of(new PlayerSlot(house, seat)), List.of(execution), net.methanium.veiled.config.GameConfigs.standard(), 1, meeting);
        var required = new WorldPreparationService().matchChunks(map);
        assertFalse(required.contains(ChunkPos.pack(4, 4)));
        for (long chunk : new long[]{ChunkPos.pack(4, 0), ChunkPos.pack(100, 0), ChunkPos.pack(0, 100),
                ChunkPos.pack(-100, 0), ChunkPos.pack(0, -100), ChunkPos.pack(200, 0)}) assertTrue(required.contains(chunk));
    }
}

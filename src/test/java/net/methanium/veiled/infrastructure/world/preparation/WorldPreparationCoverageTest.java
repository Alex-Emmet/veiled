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

    @Test void pagedCoverageMatchesLegacyFixturesWithSmallAllowances() throws Exception {
        var area = new CircularPlayArea(-33, -17, 80);
        var spawn = new PositionRegion(-1600, 64, 1600, 0, 0, 1);
        var house = new PositionRegion(1600, 64, 0, 0, 0, 1);
        var seat = new PositionRegion(0, 64, -1600, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test", area, spawn,
            List.of(new PlayerSlot(house, seat)), List.of(),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1);
        var service = new WorldPreparationService();
        var identity = new ChunkPlanIdentity("coverage", 3);
        var actual = new java.util.HashSet<Long>();
        var sealed = java.util.EnumSet.noneOf(ChunkPriority.class);
        long ordinal = 0;
        try (var reader = service.planMatchChunks(map).reader(identity)) {
            ChunkPlanPage page;
            do {
                page = reader.next(3, 2, new net.methanium.veiled.infrastructure.world.storage.IoCancellation());
                assertEquals(identity, page.identity());
                assertEquals(ordinal++, page.ordinal());
                assertTrue(page.examinedCandidates() <= 3);
                assertTrue(page.entries().size() <= 2);
                assertTrue(page.sealedPriorities().containsAll(sealed));
                for (var entry : page.entries()) {
                    assertFalse(sealed.contains(entry.priority()));
                    assertTrue(actual.add(entry.packed()), "Duplicate chunk");
                }
                sealed.addAll(page.sealedPriorities());
            } while (page.availability() != PlanAvailability.EXHAUSTED);
        }
        assertEquals(service.matchChunks(map), actual);
    }

    @Test void sparseGeometryCanReturnAnEmptyNonterminalPage() throws Exception {
        var area = new CircularPlayArea(0, 0, 128);
        var identity = new ChunkPlanIdentity("sparse", 0);
        try (var reader = new GeometryChunkPlanReader(identity, java.util.Set.of(), java.util.Set.of(),
                java.util.Set.of(), area)) {
            var first = reader.next(1, 1, new net.methanium.veiled.infrastructure.world.storage.IoCancellation());
            assertTrue(first.entries().isEmpty());
            assertEquals(PlanAvailability.PAGE, first.availability());
            assertEquals(1, first.examinedCandidates());
        }
    }
    @Test void spooledMarkersStayBoundedAndDeduplicateAcrossRunsAndGeometry() throws Exception {
        var identity = new ChunkPlanIdentity("markers", 0);
        Iterable<Long> markers = () -> java.util.stream.IntStream.range(0, 12000)
            .mapToObj(value -> ChunkPos.pack(value % 4097 - 2048, 0)).iterator();
        var expected = new java.util.HashSet<Long>();
        markers.forEach(expected::add);
        var actual = new java.util.HashSet<Long>();
        boolean sawEmptyPage = false;
        try (var reader = new GeometryChunkPlanReader(identity, java.util.Set.of(ChunkPos.pack(-2048, 0)),
                java.util.Set.of(ChunkPos.pack(2048, 0)), markers, new CircularPlayArea(0, 0, 16))) {
            ChunkPlanPage page;
            do {
                page = reader.next(17, 11, new net.methanium.veiled.infrastructure.world.storage.IoCancellation());
                assertTrue(page.examinedCandidates() <= 17);
                assertTrue(page.entries().size() <= 11);
                sawEmptyPage |= page.entries().isEmpty() && page.availability() == PlanAvailability.PAGE;
                for (var entry : page.entries()) assertTrue(actual.add(entry.packed()), "Duplicate marker");
            } while (page.availability() != PlanAvailability.EXHAUSTED);
        }
        var area = new CircularPlayArea(0, 0, 16);
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                if (area.intersectsChunk(x, z)) expected.add(ChunkPos.pack(x, z));
            }
        }
        assertTrue(sawEmptyPage);
        assertEquals(expected, actual);
    }

}
